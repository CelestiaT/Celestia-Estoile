// Android arm64. Read only the fixed-format, one-plane diagnostic image.
#include <jni.h>
#include <stdint.h>
#include <sys/mman.h>
#include <sys/ioctl.h>
#include <linux/dma-buf.h>

#include <string.h>

// Public arm64 NDK hardware_buffer.h ABI. The Java caller owns the buffer.
typedef struct AHardwareBuffer AHardwareBuffer;
typedef struct {
    uint32_t width, height, layers, format;
    uint64_t usage;
    uint32_t stride, rfu0;
    uint64_t rfu1;
} BufferDesc;
extern AHardwareBuffer *AHardwareBuffer_fromHardwareBuffer(JNIEnv *, jobject);
extern void AHardwareBuffer_describe(const AHardwareBuffer *, BufferDesc *);
extern int AHardwareBuffer_lock(AHardwareBuffer *, uint64_t, int32_t, const void *, void **);
extern int AHardwareBuffer_unlock(AHardwareBuffer *, int32_t *);

JNIEXPORT jint JNICALL Java_org_celestia_estoile_DmaFrame_readPixels(
    JNIEnv *env, jobject self, jint fd, jint offset, jint stride, jint size, jobject target) {
    enum { ROW = 256*4, HEIGHT = 256 };
    if (size <= 0 || size > 16777216 || offset < 0 || stride < ROW ||
        (int64_t)stride*(HEIGHT-1) + offset + ROW > size) return -1;
    AHardwareBuffer *hardware = AHardwareBuffer_fromHardwareBuffer(env, target);
    if (!hardware) return -5;
    BufferDesc desc;
    AHardwareBuffer_describe(hardware, &desc);
    if (desc.width != 256 || desc.height != HEIGHT || desc.layers != 1 ||
        desc.format != 1 || desc.stride < 256) return -6;
    void *base = mmap(NULL, size, PROT_READ, MAP_SHARED, fd, 0);
    if (base == MAP_FAILED) return -2;
    struct dma_buf_sync sync = { .flags = DMA_BUF_SYNC_START | DMA_BUF_SYNC_READ };
    int result = -3;
    if (ioctl(fd, DMA_BUF_IOCTL_SYNC, &sync) == 0) {
        void *out;
        const uint64_t cpu_write_rarely = 2u << 4;
        result = -7;
        if (!AHardwareBuffer_lock(hardware, cpu_write_rarely, -1, NULL, &out)) {
            for (int y = 0; y < HEIGHT; y++)
                memcpy((uint8_t *)out + (size_t)y*desc.stride*4,
                       (const uint8_t *)base + offset + stride*y, ROW);
            result = AHardwareBuffer_unlock(hardware, NULL) ? -8 : 0;
        }
        sync.flags = DMA_BUF_SYNC_END | DMA_BUF_SYNC_READ;
        if (ioctl(fd, DMA_BUF_IOCTL_SYNC, &sync)) result = -4;
    }
    munmap(base, size);
    return result;
}

// Query Android's Vulkan driver independently of the Debian Turnip ICD.
#include <vulkan/vulkan.h>
JNIEXPORT jint JNICALL Java_org_celestia_estoile_DmaFrame_vulkanFlags(JNIEnv *env, jobject self) {
    VkInstanceCreateInfo ci = { .sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO };
    VkInstance instance;
    if (vkCreateInstance(&ci, NULL, &instance) != VK_SUCCESS) return -1;
    int flags = -1;
    VkPhysicalDevice gpu;
    uint32_t count = 1;
    VkResult result = vkEnumeratePhysicalDevices(instance, &count, &gpu);
    if (count && (result == VK_SUCCESS || result == VK_INCOMPLETE)) {
        VkExtensionProperties ext[256];
        count = sizeof(ext)/sizeof(ext[0]);
        if (vkEnumerateDeviceExtensionProperties(gpu, NULL, &count, ext) == VK_SUCCESS) {
            flags = 0;
            for (uint32_t i = 0; i < count; i++) {
                const char *name = ext[i].extensionName;
                if (!strcmp(name, VK_EXT_EXTERNAL_MEMORY_DMA_BUF_EXTENSION_NAME)) flags |= 1;
                if (!strcmp(name, VK_KHR_EXTERNAL_MEMORY_FD_EXTENSION_NAME)) flags |= 2;
                if (!strcmp(name, "VK_ANDROID_external_memory_android_hardware_buffer")) flags |= 4;
            }
        }
    }
    vkDestroyInstance(instance, NULL);
    return flags;
}
