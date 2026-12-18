#include <vulkan/vulkan.h>
#include "present.h"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <dirent.h>
#include <sys/socket.h>
#include <sys/un.h>
#include <stddef.h>
#include <linux/dma-buf.h>
#include <sys/ioctl.h>
#include <sys/mman.h>

static const uint32_t vertex[] =
#include "vertex.inc"
;
static const uint32_t fragment[] =
#include "fragment.inc"
;

#define VK(call) do { VkResult result = (call); if (result != VK_SUCCESS) { \
    fprintf(stderr, "%s: VkResult %d\n", #call, result); exit(1); } } while (0)
#define INFO(type) .sType = VK_STRUCTURE_TYPE_##type
enum { WIDE = 1280, HIGH = 800, DIM = 256, BYTES = DIM * DIM * 4 };

static VkDeviceMemory allocate(VkDevice dev, VkPhysicalDevice gpu,
                               VkMemoryRequirements req, VkMemoryPropertyFlags flags, const void *chain) {
    VkPhysicalDeviceMemoryProperties mem;
    vkGetPhysicalDeviceMemoryProperties(gpu, &mem);
    for (uint32_t i = 0; i < mem.memoryTypeCount; i++) {
        if (!(req.memoryTypeBits & (1u << i)) ||
            (mem.memoryTypes[i].propertyFlags & flags) != flags) continue;
        VkDeviceMemory buffer;
        VkMemoryAllocateInfo alloc = { INFO(MEMORY_ALLOCATE_INFO),
            .pNext = chain, .allocationSize = req.size, .memoryTypeIndex = i };
        VK(vkAllocateMemory(dev, &alloc, NULL, &buffer));
        return buffer;
    }
    fprintf(stderr, "No matching memory type for flags %#x\n", flags);
    exit(1);
}

static int extension(const VkExtensionProperties *list, uint32_t size, const char *name) {
    for (uint32_t i = 0; i < size; ++i)
        if (!strcmp(list[i].extensionName, name)) return 1;
    return 0;
}

static void capabilities(VkPhysicalDevice gpu) {
    uint32_t n = 0;
    VK(vkEnumerateInstanceExtensionProperties(NULL, &n, NULL));
    VkExtensionProperties *list = calloc(n, sizeof(*list));
    if (!list) exit(1);
    VK(vkEnumerateInstanceExtensionProperties(NULL, &n, list));
    printf("Wayland=%d ", extension(list, n, "VK_KHR_wayland_surface"));
    free(list);
    VK(vkEnumerateDeviceExtensionProperties(gpu, NULL, &n, NULL));
    list = calloc(n, sizeof(*list));
    if (!list) exit(1);
    VK(vkEnumerateDeviceExtensionProperties(gpu, NULL, &n, list));
    int dma = extension(list, n, VK_EXT_EXTERNAL_MEMORY_DMA_BUF_EXTENSION_NAME);
    printf("swapchain=%d DMA-BUF=%d modifiers=%d\n",
        extension(list, n, VK_KHR_SWAPCHAIN_EXTENSION_NAME), dma,
        extension(list, n, VK_EXT_IMAGE_DRM_FORMAT_MODIFIER_EXTENSION_NAME));
    free(list);
    if (!dma) return;

    VkPhysicalDeviceExternalImageFormatInfo external = {
        INFO(PHYSICAL_DEVICE_EXTERNAL_IMAGE_FORMAT_INFO),
        .handleType = VK_EXTERNAL_MEMORY_HANDLE_TYPE_DMA_BUF_BIT_EXT };
    VkPhysicalDeviceImageFormatInfo2 query = { INFO(PHYSICAL_DEVICE_IMAGE_FORMAT_INFO_2),
        .pNext = &external, .format = VK_FORMAT_R8G8B8A8_UNORM, .type = VK_IMAGE_TYPE_2D,
        .tiling = VK_IMAGE_TILING_LINEAR, .usage = VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT };
    VkExternalImageFormatProperties ext = { INFO(EXTERNAL_IMAGE_FORMAT_PROPERTIES) };
    VkImageFormatProperties2 props = { INFO(IMAGE_FORMAT_PROPERTIES_2), .pNext = &ext };
    VkResult result = vkGetPhysicalDeviceImageFormatProperties2(gpu, &query, &props);
    VkExternalMemoryFeatureFlags f = ext.externalMemoryProperties.externalMemoryFeatures;
    printf("Linear RGBA8: query=%d import=%d export=%d\n", result,
        !!(f & VK_EXTERNAL_MEMORY_FEATURE_IMPORTABLE_BIT),
        !!(f & VK_EXTERNAL_MEMORY_FEATURE_EXPORTABLE_BIT));
}

static void report_kgsl(void) {
    DIR *fds = opendir("/proc/self/fd");
    if (!fds) return;
    struct dirent *entry;
    while ((entry = readdir(fds))) {
        char path[256];
        ssize_t n = readlinkat(dirfd(fds), entry->d_name, path, sizeof(path)-1);
        if (n < 0) continue;
        path[n] = 0;
        if (!strcmp(path, "/dev/kgsl-3d0")) {
            puts("KGSL: /dev/kgsl-3d0");
            break;
        }
    }
    closedir(fds);
}

// One-shot, same-device probe. The producer has waited for its Vulkan fence.
// Only metadata travels in the stream. The kernel retains the queued DMA-BUF.
static int send_frame(int fd, VkSubresourceLayout layout, VkDeviceSize size) {
    const char *name = getenv("ESTOILE_FRAME_SOCKET");
    if (!name) return 0;
    struct sockaddr_un addr = { .sun_family = AF_UNIX };
    size_t len = strlen(name);
    if (!len || len >= sizeof(addr.sun_path)) return 1;
    memcpy(addr.sun_path+1, name, len);
    int sock = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (sock < 0) return 1;
    int failed = 1;
    if (!connect(sock, (struct sockaddr *)&addr, offsetof(struct sockaddr_un, sun_path)+1+len)) {
        uint64_t header[] = { DIM, DIM, VK_FORMAT_R8G8B8A8_UNORM, layout.offset, layout.rowPitch, size };
        struct iovec vec = { header, sizeof(header) };
        union { struct cmsghdr align; char bytes[CMSG_SPACE(sizeof(int))]; } control = {0};
        struct msghdr msg = { .msg_iov = &vec, .msg_iovlen = 1,
            .msg_control = control.bytes, .msg_controllen = sizeof(control) };
        struct cmsghdr *c = CMSG_FIRSTHDR(&msg);
        c->cmsg_level = SOL_SOCKET;
        c->cmsg_type = SCM_RIGHTS;
        c->cmsg_len = CMSG_LEN(sizeof(int));
        memcpy(CMSG_DATA(c), &fd, sizeof(fd));
        failed = sendmsg(sock, &msg, MSG_NOSIGNAL) != sizeof(header);
    }
    if (failed) perror("DMA-BUF transfer");
    close(sock);
    return failed;
}

static int verify_fd(VkDevice device, VkImage image, VkDeviceMemory mem, const void *expected) {
    PFN_vkGetMemoryFdKHR exportFd = (PFN_vkGetMemoryFdKHR)vkGetDeviceProcAddr(device, "vkGetMemoryFdKHR");
    if (!exportFd) return 1;
    VkMemoryGetFdInfoKHR info = { INFO(MEMORY_GET_FD_INFO_KHR), .memory = mem,
        .handleType = VK_EXTERNAL_MEMORY_HANDLE_TYPE_DMA_BUF_BIT_EXT };
    int fd;
    VK(exportFd(device, &info, &fd));
    VkImageSubresource sub = { .aspectMask = VK_IMAGE_ASPECT_COLOR_BIT };
    VkSubresourceLayout layout;
    vkGetImageSubresourceLayout(device, image, &sub, &layout);
    VkMemoryRequirements req;
    vkGetImageMemoryRequirements(device, image, &req);
    int failed = 1;
    if (layout.rowPitch < DIM * 4 || layout.offset + layout.rowPitch * (DIM-1) + DIM * 4 > req.size) {
        close(fd);
        return 1;
    }
    unsigned char *map = mmap(NULL, req.size, PROT_READ, MAP_SHARED, fd, 0);
    if (map == MAP_FAILED) { perror("DMA-BUF mmap"); close(fd); return 1; }
    struct dma_buf_sync sync = { .flags = DMA_BUF_SYNC_START | DMA_BUF_SYNC_READ };
    if (ioctl(fd, DMA_BUF_IOCTL_SYNC, &sync) < 0) {
        perror("DMA-BUF sync start");
    } else {
        failed = 0;
        for (int y = 0; y < DIM; y++) {
            if (memcmp(map + layout.offset + y * layout.rowPitch,
                       (const unsigned char *)expected + y * DIM * 4, DIM * 4)) failed = 1;
        }
        sync.flags = DMA_BUF_SYNC_END | DMA_BUF_SYNC_READ;
        if (ioctl(fd, DMA_BUF_IOCTL_SYNC, &sync) < 0) { perror("DMA-BUF sync end"); failed = 1; }
    }
    munmap(map, req.size);
    if (!failed) failed = send_frame(fd, layout, req.size);
    close(fd);
    printf("DMA-BUF stride=%lu: %s\n", (unsigned long)layout.rowPitch,
           failed ? "verification failed" : "all rows matched");
    return failed;
}

// Receive an Android allocation, never a guest readback or an exported copy.
static int receive_target(int *channel) {
    const char *name = getenv("ESTOILE_FRAME_SOCKET");
    struct sockaddr_un addr = { .sun_family = AF_UNIX };
    if (!name || !*name || strlen(name) >= sizeof(addr.sun_path)) return -1;
    memcpy(addr.sun_path+1, name, strlen(name));
    int sock = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (sock < 0) return -1;
    if (connect(sock, (struct sockaddr *)&addr, offsetof(struct sockaddr_un, sun_path)+1+strlen(name))) {
        perror("AHB connect");
        close(sock);
        return -1;
    }
    char tag;
    struct iovec vec = { &tag, 1 };
    union { struct cmsghdr align; char bytes[CMSG_SPACE(sizeof(int))]; } control = {0};
    struct msghdr msg = { .msg_iov = &vec, .msg_iovlen = 1,
        .msg_control = control.bytes, .msg_controllen = sizeof(control) };
    ssize_t n = recvmsg(sock, &msg, MSG_CMSG_CLOEXEC);
    *channel = sock;
    struct cmsghdr *c = CMSG_FIRSTHDR(&msg);
    if (n != 1 || tag != 'A' || (msg.msg_flags & MSG_CTRUNC) || !c ||
        c->cmsg_level != SOL_SOCKET || c->cmsg_type != SCM_RIGHTS ||
        c->cmsg_len != CMSG_LEN(sizeof(int))) return -1;
    int fd;
    memcpy(&fd, CMSG_DATA(c), sizeof(fd));
    return fd;
}

static int check_target(int fd, VkDevice dev, VkImage image, VkMemoryRequirements *req) {
    VkImageSubresource sub = { .aspectMask = VK_IMAGE_ASPECT_COLOR_BIT };
    VkSubresourceLayout layout;
    vkGetImageSubresourceLayout(dev, image, &sub, &layout);
    off_t size = lseek(fd, 0, SEEK_END);
    printf("AHB bytes=%ld required=%lu offset=%lu stride=%lu\n", (long)size,
           (unsigned long)req->size, (unsigned long)layout.offset, (unsigned long)layout.rowPitch);
    if (size < WIDE*HIGH*4 || (VkDeviceSize)size < req->size || layout.offset ||
        layout.rowPitch != WIDE*4 || lseek(fd, 0, SEEK_SET) < 0) return 1;
    uint32_t *p = mmap(NULL, WIDE*HIGH*4, PROT_READ, MAP_SHARED, fd, 0);
    if (p == MAP_FAILED) { perror("AHB mmap"); return 1; }
    struct dma_buf_sync sync = { .flags = DMA_BUF_SYNC_START | DMA_BUF_SYNC_READ };
    int failed = ioctl(fd, DMA_BUF_IOCTL_SYNC, &sync);
    if (!failed) {
        for (uint32_t i = 0; i < WIDE*HIGH; i++) {
            if (p[i] != (0xffa50000u | i)) { failed = 1; break; }
        }
        sync.flags = DMA_BUF_SYNC_END | DMA_BUF_SYNC_READ;
        if (ioctl(fd, DMA_BUF_IOCTL_SYNC, &sync)) failed = 1;
    }
    munmap(p, WIDE*HIGH*4);
    if (failed) { puts("AHB linear layout mismatch"); return 1; }
    PFN_vkGetMemoryFdPropertiesKHR query = (PFN_vkGetMemoryFdPropertiesKHR)
        vkGetDeviceProcAddr(dev, "vkGetMemoryFdPropertiesKHR");
    if (!query) return 1;
    VkMemoryFdPropertiesKHR props = { INFO(MEMORY_FD_PROPERTIES_KHR) };
    VK(query(dev, VK_EXTERNAL_MEMORY_HANDLE_TYPE_DMA_BUF_BIT_EXT, fd, &props));
    req->memoryTypeBits &= props.memoryTypeBits;
    printf("AHB sentinel matched, memory types=%#x\n", req->memoryTypeBits);
    return !req->memoryTypeBits;
}

int main(int argc, char **argv) {
    int direct = argc == 2 && !strcmp(argv[1], "--ahb");
    int reverse = argc == 2 && !strcmp(argv[1], "--pool");
    int stream = argc == 2 && (!strcmp(argv[1], "--wayland") || reverse);
    int shared = direct || stream;
    int external = shared || (argc == 2 && !strcmp(argv[1], "--dmabuf"));
    setbuf(stdout, NULL);
    VkApplicationInfo app = { INFO(APPLICATION_INFO), .pApplicationName = "Celestia-Estoile",
                               .apiVersion = VK_API_VERSION_1_2 };
    VkInstanceCreateInfo create = { INFO(INSTANCE_CREATE_INFO), .pApplicationInfo = &app };
    VkInstance instance;
    VK(vkCreateInstance(&create, NULL, &instance));
    VkPhysicalDevice gpu;
    uint32_t count = 1;
    VK(vkEnumeratePhysicalDevices(instance, &count, &gpu));
    if (!count) { fputs("No Vulkan device\n", stderr); return 1; }
    VkPhysicalDeviceDriverProperties driver = { INFO(PHYSICAL_DEVICE_DRIVER_PROPERTIES) };
    VkPhysicalDeviceProperties2 props = { INFO(PHYSICAL_DEVICE_PROPERTIES_2), .pNext = &driver };
    vkGetPhysicalDeviceProperties2(gpu, &props);
    VkPhysicalDeviceProperties *p = &props.properties;
    printf("%s · %s · Vulkan %u.%u.%u\n%s\n", p->deviceName, driver.driverName,
           VK_VERSION_MAJOR(p->apiVersion), VK_VERSION_MINOR(p->apiVersion),
           VK_VERSION_PATCH(p->apiVersion), driver.driverInfo);
    if (p->vendorID != 0x5143 || !strstr(p->deviceName, "660") ||
        driver.driverID != VK_DRIVER_ID_MESA_TURNIP || p->deviceType != VK_PHYSICAL_DEVICE_TYPE_INTEGRATED_GPU) {
        fputs("Expected Qualcomm Adreno 660 with Turnip\n", stderr);
        return 1;
    }
    capabilities(gpu);
    vkGetPhysicalDeviceQueueFamilyProperties(gpu, &count, NULL);
    VkQueueFamilyProperties *families = calloc(count, sizeof(*families));
    if (!families) return 1;
    vkGetPhysicalDeviceQueueFamilyProperties(gpu, &count, families);
    uint32_t q = 0;
    while (q < count && !(families[q].queueFlags & VK_QUEUE_GRAPHICS_BIT)) q++;
    free(families);
    if (q == count) { fputs("No graphics queue\n", stderr); return 1; }
    float priority = 1;
    VkDeviceQueueCreateInfo queueInfo = { INFO(DEVICE_QUEUE_CREATE_INFO), .queueFamilyIndex = q,
        .queueCount = 1, .pQueuePriorities = &priority };
    const char *extensions[] = {VK_KHR_EXTERNAL_MEMORY_FD_EXTENSION_NAME, VK_EXT_EXTERNAL_MEMORY_DMA_BUF_EXTENSION_NAME};
    VkDeviceCreateInfo deviceInfo = { INFO(DEVICE_CREATE_INFO), .queueCreateInfoCount = 1,
        .pQueueCreateInfos = &queueInfo, .enabledExtensionCount = external ? 2 : 0,
        .ppEnabledExtensionNames = extensions };
    VkDevice dev;
    VK(vkCreateDevice(gpu, &deviceInfo, NULL, &dev));
    report_kgsl();
    VkQueue queue;
    vkGetDeviceQueue(dev, q, 0, &queue);

    const uint32_t width = shared ? WIDE : DIM, height = shared ? HIGH : DIM;
    VkFormat format = VK_FORMAT_R8G8B8A8_UNORM;
    VkImageCreateInfo img = { INFO(IMAGE_CREATE_INFO), .imageType = VK_IMAGE_TYPE_2D,
        .format = format, .extent = {width,height,1}, .mipLevels = 1, .arrayLayers = 1,
        .samples = VK_SAMPLE_COUNT_1_BIT, .tiling = VK_IMAGE_TILING_OPTIMAL,
        .usage = VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | (shared ? 0 : VK_IMAGE_USAGE_TRANSFER_SRC_BIT) };
    VkExternalMemoryImageCreateInfo extImage = { INFO(EXTERNAL_MEMORY_IMAGE_CREATE_INFO),
        .handleTypes = VK_EXTERNAL_MEMORY_HANDLE_TYPE_DMA_BUF_BIT_EXT };
    if (external) {
        img.tiling = VK_IMAGE_TILING_LINEAR;
        img.pNext = &extImage;
    }
    int imported[SLOTS] = {0};
    if (reverse) {
        for (unsigned i = 0; i < SLOTS; i++) {
            int peer;
            imported[i] = receive_target(&peer);
            if (imported[i] < 0) return 1;
            close(peer);
        }
    }
    if (stream) present_open(width, height);
    VkMemoryRequirements req;
    int channel = -1;
    const unsigned countImages = stream ? SLOTS : 1;
    VkImage images[SLOTS];
    VkDeviceMemory allocations[SLOTS];
    VkImageView views[SLOTS];
    VkFramebuffer frames[SLOTS];
    VkImageSubresourceRange range = {VK_IMAGE_ASPECT_COLOR_BIT,0,1,0,1};
    VkBuffer dst = VK_NULL_HANDLE;
    VkDeviceMemory host = VK_NULL_HANDLE;
    if (!shared) {
        VkBufferCreateInfo buf = { INFO(BUFFER_CREATE_INFO), .size = BYTES,
            .usage = VK_BUFFER_USAGE_TRANSFER_DST_BIT };
        VK(vkCreateBuffer(dev, &buf, NULL, &dst));
        vkGetBufferMemoryRequirements(dev, dst, &req);
        host = allocate(dev, gpu, req,
            VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT, NULL);
        VK(vkBindBufferMemory(dev, dst, host, 0));
    }
    VkImageLayout finalLayout = shared ? VK_IMAGE_LAYOUT_GENERAL : VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL;
    VkAttachmentDescription color = { .format = format, .samples = VK_SAMPLE_COUNT_1_BIT,
        .loadOp = VK_ATTACHMENT_LOAD_OP_DONT_CARE, .storeOp = VK_ATTACHMENT_STORE_OP_STORE,
        .initialLayout = VK_IMAGE_LAYOUT_UNDEFINED,
        .finalLayout = finalLayout };
    VkAttachmentReference ref = {0, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL};
    VkSubpassDescription sub = { .pipelineBindPoint = VK_PIPELINE_BIND_POINT_GRAPHICS,
        .colorAttachmentCount = 1, .pColorAttachments = &ref };
    VkSubpassDependency dep = { .srcSubpass = 0, .dstSubpass = VK_SUBPASS_EXTERNAL,
        .srcStageMask = VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT,
        .dstStageMask = VK_PIPELINE_STAGE_TRANSFER_BIT,
        .srcAccessMask = VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT, .dstAccessMask = VK_ACCESS_TRANSFER_READ_BIT };
    VkRenderPassCreateInfo render = { INFO(RENDER_PASS_CREATE_INFO), .attachmentCount = 1,
        .pAttachments = &color, .subpassCount = 1, .pSubpasses = &sub, .dependencyCount = shared ? 0 : 1, .pDependencies = &dep };
    VkRenderPass pass;
    VK(vkCreateRenderPass(dev, &render, NULL, &pass));
    for (unsigned i = 0; i < countImages; i++) {
        VkImage image;
        VK(vkCreateImage(dev, &img, NULL, &image));
        vkGetImageMemoryRequirements(dev, image, &req);
        VkMemoryDedicatedAllocateInfo dedicated = { INFO(MEMORY_DEDICATED_ALLOCATE_INFO), .image = image };
        VkExportMemoryAllocateInfo exportMemory = { INFO(EXPORT_MEMORY_ALLOCATE_INFO),
            .pNext = &dedicated, .handleTypes = extImage.handleTypes };
        VkImportMemoryFdInfoKHR importMemory = { INFO(IMPORT_MEMORY_FD_INFO_KHR),
            .pNext = &dedicated, .handleType = VK_EXTERNAL_MEMORY_HANDLE_TYPE_DMA_BUF_BIT_EXT };
        const void *chain = external ? &exportMemory : NULL;
        if (direct || reverse) {
            int fd = reverse ? dup(imported[i]) : receive_target(&channel);
            if (fd < 0) { puts("Missing AHB fd"); return 1; }
            if (check_target(fd, dev, image, &req)) { close(fd); return 1; }
            importMemory.fd = fd; // Vulkan takes ownership on successful allocation.
            chain = &importMemory;
        }
        VkDeviceMemory pixels = allocate(dev, gpu, req, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT, chain);
        VK(vkBindImageMemory(dev, image, pixels, 0));
        VkImageViewCreateInfo viewInfo = { INFO(IMAGE_VIEW_CREATE_INFO), .image = image,
            .viewType = VK_IMAGE_VIEW_TYPE_2D, .format = format,
            .subresourceRange = range };
        VkImageView view;
        VK(vkCreateImageView(dev, &viewInfo, NULL, &view));
        VkFramebufferCreateInfo frame = { INFO(FRAMEBUFFER_CREATE_INFO), .renderPass = pass,
            .attachmentCount = 1, .pAttachments = &view, .width = width, .height = height, .layers = 1 };
        VkFramebuffer framebuffer;
        VK(vkCreateFramebuffer(dev, &frame, NULL, &framebuffer));
        images[i] = image;
        allocations[i] = pixels;
        views[i] = view;
        frames[i] = framebuffer;
        if (reverse) {
            present_register(i, imported[i], 0, width*4);
        } else if (stream) {
            VkImageSubresource sub = { .aspectMask = VK_IMAGE_ASPECT_COLOR_BIT };
            VkSubresourceLayout plane;
            vkGetImageSubresourceLayout(dev,image,&sub,&plane);
            PFN_vkGetMemoryFdKHR exportFd = (PFN_vkGetMemoryFdKHR)vkGetDeviceProcAddr(dev,"vkGetMemoryFdKHR");
            if (!exportFd || plane.offset > UINT32_MAX || plane.rowPitch > UINT32_MAX) return 1;
            VkMemoryGetFdInfoKHR info = { INFO(MEMORY_GET_FD_INFO_KHR), .memory = pixels,
                .handleType = VK_EXTERNAL_MEMORY_HANDLE_TYPE_DMA_BUF_BIT_EXT };
            int fd;
            VK(exportFd(dev,&info,&fd));
            present_register(i,fd,plane.offset,plane.rowPitch);
        }
    }

    VkPipelineShaderStageCreateInfo stages[2] = {
        { INFO(PIPELINE_SHADER_STAGE_CREATE_INFO), .stage = VK_SHADER_STAGE_VERTEX_BIT, .pName = "main" },
        { INFO(PIPELINE_SHADER_STAGE_CREATE_INFO), .stage = VK_SHADER_STAGE_FRAGMENT_BIT, .pName = "main" }
    };
    for (int i = 0; i < 2; i++) {
        VkShaderModuleCreateInfo shader = { INFO(SHADER_MODULE_CREATE_INFO),
            .codeSize = i ? sizeof(fragment) : sizeof(vertex), .pCode = i ? fragment : vertex };
        VK(vkCreateShaderModule(dev, &shader, NULL, &stages[i].module));
    }
    VkPushConstantRange phase = { VK_SHADER_STAGE_FRAGMENT_BIT, 0, sizeof(uint32_t) };
    VkPipelineLayoutCreateInfo layoutInfo = { INFO(PIPELINE_LAYOUT_CREATE_INFO),
        .pushConstantRangeCount = 1, .pPushConstantRanges = &phase };
    VkPipelineLayout layout;
    VK(vkCreatePipelineLayout(dev, &layoutInfo, NULL, &layout));
    VkViewport viewport = {0,0,width,height,0,1};
    VkRect2D rect = {{0,0},{width,height}};
    VkPipelineVertexInputStateCreateInfo vi = { INFO(PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO) };
    VkPipelineInputAssemblyStateCreateInfo ia = { INFO(PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO),
        .topology = VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST };
    VkPipelineViewportStateCreateInfo vp = { INFO(PIPELINE_VIEWPORT_STATE_CREATE_INFO),
        .viewportCount = 1, .pViewports = &viewport, .scissorCount = 1, .pScissors = &rect };
    VkPipelineRasterizationStateCreateInfo rs = { INFO(PIPELINE_RASTERIZATION_STATE_CREATE_INFO), .lineWidth = 1 };
    VkPipelineMultisampleStateCreateInfo ms = { INFO(PIPELINE_MULTISAMPLE_STATE_CREATE_INFO),
        .rasterizationSamples = VK_SAMPLE_COUNT_1_BIT };
    VkPipelineColorBlendAttachmentState blend = { .colorWriteMask = 15 };
    VkPipelineColorBlendStateCreateInfo cb = { INFO(PIPELINE_COLOR_BLEND_STATE_CREATE_INFO),
        .attachmentCount = 1, .pAttachments = &blend };
    VkGraphicsPipelineCreateInfo pipelineInfo = { INFO(GRAPHICS_PIPELINE_CREATE_INFO),
        .stageCount = 2, .pStages = stages, .pVertexInputState = &vi, .pInputAssemblyState = &ia,
        .pViewportState = &vp, .pRasterizationState = &rs, .pMultisampleState = &ms,
        .pColorBlendState = &cb, .layout = layout, .renderPass = pass };
    VkPipeline pipeline;
    VK(vkCreateGraphicsPipelines(dev, VK_NULL_HANDLE, 1, &pipelineInfo, NULL, &pipeline));

    VkCommandPoolCreateInfo poolInfo = { INFO(COMMAND_POOL_CREATE_INFO), .queueFamilyIndex = q };
    VkCommandPool pool;
    VK(vkCreateCommandPool(dev, &poolInfo, NULL, &pool));
    VkCommandBufferAllocateInfo alloc = { INFO(COMMAND_BUFFER_ALLOCATE_INFO), .commandPool = pool,
        .commandBufferCount = 1, .level = VK_COMMAND_BUFFER_LEVEL_PRIMARY };
    VkCommandBuffer cmd;
    VK(vkAllocateCommandBuffers(dev, &alloc, &cmd));
    VkFenceCreateInfo fenceInfo = { INFO(FENCE_CREATE_INFO) };
    VkFence fence;
    VK(vkCreateFence(dev, &fenceInfo, NULL, &fence));
    for (uint32_t index = 0; stream || index < (direct ? 3u : 1u); index++) {
        unsigned slot = index % countImages;
        if (stream) present_wait(slot);
        VkImage image = images[slot];
        VkFramebuffer framebuffer = frames[slot];
        if (index) {
            VK(vkResetFences(dev, 1, &fence));
            VK(vkResetCommandPool(dev, pool, 0));
        }
        VkCommandBufferBeginInfo start = { INFO(COMMAND_BUFFER_BEGIN_INFO) };
        VK(vkBeginCommandBuffer(cmd, &start));
        if (direct || reverse || (stream && index >= SLOTS)) {
            // Peer has finished reading. Discard prior pixels before a full redraw.
            VkImageMemoryBarrier acquire = { INFO(IMAGE_MEMORY_BARRIER),
                .dstAccessMask = VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT,
                .oldLayout = VK_IMAGE_LAYOUT_UNDEFINED, .newLayout = VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL,
                .srcQueueFamilyIndex = VK_QUEUE_FAMILY_EXTERNAL, .dstQueueFamilyIndex = q,
                .image = image, .subresourceRange = range };
            vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT,
                VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT, 0, 0, NULL, 0, NULL, 1, &acquire);
        }
        VkRenderPassBeginInfo begin = { INFO(RENDER_PASS_BEGIN_INFO), .renderPass = pass,
            .framebuffer = framebuffer, .renderArea = rect };
        vkCmdBeginRenderPass(cmd, &begin, VK_SUBPASS_CONTENTS_INLINE);
        vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, pipeline);
        uint32_t phaseIndex = stream ? 3 + index % 720 : index;
        vkCmdPushConstants(cmd, layout, VK_SHADER_STAGE_FRAGMENT_BIT, 0, sizeof(phaseIndex), &phaseIndex);
        vkCmdDraw(cmd, 3, 1, 0, 0);
        vkCmdEndRenderPass(cmd);
        if (!shared) {
            VkBufferImageCopy copy = { .imageSubresource = {VK_IMAGE_ASPECT_COLOR_BIT,0,0,1}, .imageExtent = {DIM,DIM,1} };
            vkCmdCopyImageToBuffer(cmd, image, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, dst, 1, &copy);
            VkMemoryBarrier barrier = { INFO(MEMORY_BARRIER), .srcAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT,
                .dstAccessMask = VK_ACCESS_HOST_READ_BIT };
            vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_HOST_BIT,
                0, 1, &barrier, 0, NULL, 0, NULL);
        }
        if (external) {
            VkImageMemoryBarrier release = { INFO(IMAGE_MEMORY_BARRIER),
                .srcAccessMask = VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT | (shared ? 0 : VK_ACCESS_TRANSFER_READ_BIT),
                .oldLayout = finalLayout, .newLayout = VK_IMAGE_LAYOUT_GENERAL,
                .srcQueueFamilyIndex = q, .dstQueueFamilyIndex = VK_QUEUE_FAMILY_EXTERNAL,
                .image = image, .subresourceRange = range };
            vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT,
                0, 0, NULL, 0, NULL, 1, &release);
        }
        VK(vkEndCommandBuffer(cmd));
        VkSubmitInfo submit = { INFO(SUBMIT_INFO), .commandBufferCount = 1, .pCommandBuffers = &cmd };
        VK(vkQueueSubmit(queue, 1, &submit, fence));
        VK(vkWaitForFences(dev, 1, &fence, VK_TRUE, 5000000000ULL));
        if (stream) present_commit(slot);
        if (direct) {
            uint8_t tag = index, ack;
            if (send(channel, &tag, 1, MSG_NOSIGNAL) != 1 ||
                recv(channel, &ack, 1, 0) != 1 || ack != tag) return 1;
            printf("AHB frame %u fence and readback acknowledged\n", index);
        }
    }
    if (direct) close(channel);
    unsigned errors = 0;
    if (!shared) {
        void *data;
        VK(vkMapMemory(dev, host, 0, BYTES, 0, &data));
        for (int y = 0; y < DIM; y++) for (int x = 0; x < DIM; x++) {
            unsigned char expected[] = {x, y, ((x/32 ^ y/32) & 1) * 255, 255};
            if (memcmp((unsigned char *)data + 4 * (y * DIM + x), expected, 4)) errors++;
        }
        printf("RGBA8: %u / %u pixels matched\n", DIM * DIM - errors, DIM * DIM);
        if (external && !errors) errors = verify_fd(dev, images[0], allocations[0], data);
        if (!external && !errors) {
            FILE *out = fopen("frame.rgba", "wb");
            if (!out || fwrite(data, 1, BYTES, out) != BYTES || fclose(out)) return 1;
        }
        vkUnmapMemory(dev, host);
    }
    vkDestroyFence(dev, fence, NULL);
    vkDestroyCommandPool(dev, pool, NULL);
    vkDestroyPipeline(dev, pipeline, NULL);
    vkDestroyPipelineLayout(dev, layout, NULL);
    for (int i = 0; i < 2; i++) vkDestroyShaderModule(dev, stages[i].module, NULL);
    for (unsigned i = 0; i < countImages; ++i) {
        vkDestroyFramebuffer(dev, frames[i], NULL);
        vkDestroyImageView(dev, views[i], NULL);
        vkDestroyImage(dev, images[i], NULL);
        vkFreeMemory(dev, allocations[i], NULL);
    }
    vkDestroyRenderPass(dev, pass, NULL);
    vkDestroyBuffer(dev, dst, NULL);
    vkFreeMemory(dev, host, NULL);
    vkDestroyDevice(dev, NULL);
    vkDestroyInstance(instance, NULL);
    return errors != 0;
}
