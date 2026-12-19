// KWin 6.8.4 enumerates explicit nodes, but libdrm cannot enumerate KGSL.
// Match only the feedback device for the explicitly selected render node.
#include <sys/stat.h>
extern void *find_device(void *, dev_t) __asm__("_ZNK4KWin10GpuManager10findDeviceEm");
void *compatible(void *, dev_t) __asm__("_ZNK4KWin10GpuManager22compatibleRenderDeviceEm");
void *compatible(void *manager, dev_t id) {
    struct stat info;
    if (stat("/dev/kgsl-3d0", &info) || info.st_rdev != id) return 0;
    return find_device(manager, id);
}

// Android app UIDs cannot subscribe to the udev netlink multicast group.
// This single-GPU session has no hotplug. Keep the notifier permanently idle.
#include <sys/eventfd.h>
#include <unistd.h>
static int idle_fd = -1;
void *udev_monitor_new_from_netlink(void *udev, const char *name) {
    if (idle_fd < 0) idle_fd = eventfd(0, EFD_NONBLOCK | EFD_CLOEXEC);
    return &idle_fd;
}
int udev_monitor_get_fd(void *m) { return idle_fd; }
int udev_monitor_enable_receiving(void *m) { return 0; }
int udev_monitor_filter_add_match_subsystem_devtype(void *m,const char *s,const char *t) { return 0; }
void *udev_monitor_unref(void *m) { return 0; }

// KWin 6.8's WaylandEglLayer flushes before submitting a linear DMA-BUF.
// Its release fence stays in the swapchain. The outer CPU reader on KGSL
// has no acquire fence and DMA_BUF_IOCTL_SYNC alone did not order these
// writes. Complete them here in the producer's GL context. This shim is
// loaded with ld.so --preload only in the nested KWin process.
extern void (*epoxy_glFinish)(void);
static void finish_before_handoff(void) {
    epoxy_glFinish();
}
void (*epoxy_glFlush)(void) = finish_before_handoff;
