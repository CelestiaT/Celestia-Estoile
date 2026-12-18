// Android arm64. Read only the fixed-format, one-plane diagnostic image.
#include <jni.h>
#include <fcntl.h>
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

// Device-specific gralloc probe. Treat fd[0] as a candidate only. The guest
// must verify the entire linear test pattern before giving the FD to Vulkan.
typedef struct { int version, numFds, numInts, data[]; } NativeHandle;
extern const NativeHandle *AHardwareBuffer_getNativeHandle(const AHardwareBuffer *);

JNIEXPORT jint JNICALL Java_org_celestia_estoile_DmaFrame_prepareTarget(
    JNIEnv *env, jobject self, jobject target) {
    AHardwareBuffer *hardware = AHardwareBuffer_fromHardwareBuffer(env, target);
    if (!hardware) return -1;
    BufferDesc desc;
    AHardwareBuffer_describe(hardware, &desc);
    if (desc.width != 1280 || desc.height != 800 || desc.layers != 1 ||
        desc.format != 1 || desc.stride != 1280) return -2;
    const NativeHandle *handle = AHardwareBuffer_getNativeHandle(hardware);
    if (!handle || handle->numFds < 1) return -3;
    void *out;
    if (AHardwareBuffer_lock(hardware, 3u << 4, -1, NULL, &out)) return -4;
    uint32_t *pixels = out;
    for (uint32_t i = 0; i < 1280*800; ++i) pixels[i] = 0xffa50000u | i;
    if (AHardwareBuffer_unlock(hardware, NULL)) return -5;
    return fcntl(handle->data[0], F_DUPFD_CLOEXEC, 0);
}

// Called with a current GLES context and a bound GL_TEXTURE_2D. Preserve the
// contents written by Turnip. The texture retains the image storage.
extern void *eglGetProcAddress(const char *);
extern void *eglGetCurrentDisplay(void);
JNIEXPORT jint JNICALL Java_org_celestia_estoile_DmaFrame_bindTexture(
    JNIEnv *env, jobject self, jobject target) {
    typedef void *(*Native)(const AHardwareBuffer *);
    typedef void *(*Create)(void *, void *, unsigned, void *, const int *);
    typedef unsigned (*Destroy)(void *, void *);
    typedef void (*Bind)(unsigned, void *);
    Native native = (Native)eglGetProcAddress("eglGetNativeClientBufferANDROID");
    Create create = (Create)eglGetProcAddress("eglCreateImageKHR");
    Destroy destroy = (Destroy)eglGetProcAddress("eglDestroyImageKHR");
    Bind bind = (Bind)eglGetProcAddress("glEGLImageTargetTexture2DOES");
    if (!native || !create || !destroy || !bind) return -1;
    AHardwareBuffer *hardware = AHardwareBuffer_fromHardwareBuffer(env, target);
    void *display = eglGetCurrentDisplay();
    if (!hardware || !display) return -2;
    const int attrs[] = {0x30d2, 1, 0x3038}; // EGL_IMAGE_PRESERVED_KHR, EGL_TRUE, EGL_NONE
    void *image = create(display, NULL, 0x3140, native(hardware), attrs); // EGL_NATIVE_BUFFER_ANDROID
    if (!image) return -3;
    bind(0x0de1, image);
    destroy(display, image);
    return 0;
}
