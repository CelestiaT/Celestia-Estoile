// linux-dmabuf v3/v4, single opaque RGBA plane, explicit DRM_FORMAT_MOD_LINEAR.
#include "dmabuf.h"
#include "linux-dmabuf-v1-server-protocol.h"
#include <linux/dma-buf.h>
#include <sys/ioctl.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <stdlib.h>
#include <unistd.h>
#include <string.h>

#define ABGR8888 0x34324241u
#define XBGR8888 0x34324258u
#define ARGB8888 0x34325241u
#define XRGB8888 0x34325258u
#define ARGS struct wl_client *client, struct wl_resource *resource
#define ERROR(type) ZWP_LINUX_BUFFER_PARAMS_V1_ERROR_##type

struct plane {
    int fd, used, slot;
    uint32_t stride, offset, format;
    size_t length;
    void *base;
};
static int width, height;
static struct wl_client **owner;
static void destroy(ARGS) { wl_resource_destroy(resource); }
static const struct wl_buffer_interface buffer_ops = { .destroy = destroy };

// For our own pool only, match the underlying allocation, never the FD number.
static struct stat identity[3];
static int count;
int register_slot(int slot, int fd) {
    if (slot != count || slot >= 3 || fstat(fd, &identity[slot])) return -1;
    for (int i = 0; i < slot; i++)
        if (identity[i].st_dev == identity[slot].st_dev &&
            identity[i].st_ino == identity[slot].st_ino) return -1;
    count++;
    return 0;
}
int dma_slot(struct wl_resource *buffer) {
    if (!wl_resource_instance_of(buffer, &wl_buffer_interface, &buffer_ops)) return -1;
    struct plane *p = wl_resource_get_user_data(buffer);
    return p->slot;
}

static void dispose(struct wl_resource *r) {
    struct plane *p = wl_resource_get_user_data(r);
    if (p->base) munmap(p->base, p->length);
    if (p->fd >= 0) close(p->fd);
    free(p);
}

static int sync_read(int fd, uint64_t phase) {
    struct dma_buf_sync s = { .flags = phase | DMA_BUF_SYNC_READ };
    return ioctl(fd, DMA_BUF_IOCTL_SYNC, &s);
}

// Android GLES 3 client memory upload. GLES consumes the source before
// returning, so KWin can reuse it without waiting for the subsequent draw.
extern void glPixelStorei(unsigned name, int value);
extern void glTexSubImage2D(unsigned target, int level, int x, int y, int w, int h,
                            unsigned format, unsigned type, const void *pixels);
enum { TEXTURE_2D=0x0de1, RGBA=0x1908, UNSIGNED_BYTE=0x1401, UNPACK_ROW_LENGTH=0x0cf2 };

int upload_dma(struct wl_resource *buffer, int x, int y, int w, int h, int *swap) {
    if (!wl_resource_instance_of(buffer, &wl_buffer_interface, &buffer_ops)) return -1;
    struct plane *p = wl_resource_get_user_data(buffer);
    if (!p->base || x < 0 || y < 0 || w <= 0 || h <= 0 || w > width-x || h > height-y) return -1;
    if (sync_read(p->fd, DMA_BUF_SYNC_START)) return -1;
    glPixelStorei(UNPACK_ROW_LENGTH, p->stride/4);
    glTexSubImage2D(TEXTURE_2D, 0, x, y, w, h, RGBA, UNSIGNED_BYTE,
                    (char *)p->base + p->offset + y*p->stride + x*4);
    glPixelStorei(UNPACK_ROW_LENGTH, 0);
    *swap = p->format == XRGB8888 || p->format == ARGB8888;
    return sync_read(p->fd, DMA_BUF_SYNC_END);
}

int copy_dma(struct wl_resource *buffer, void *pixels) {
    if (!wl_resource_instance_of(buffer, &wl_buffer_interface, &buffer_ops)) return -1;
    struct plane *p = wl_resource_get_user_data(buffer);
    if (sync_read(p->fd, DMA_BUF_SYNC_START)) return -1;
    for (int y = 0; y < height; y++) {
        uint32_t *out = (uint32_t *)pixels + y*width;
        const uint32_t *src = (const uint32_t *)((char *)p->base + p->offset + y*p->stride);
        if (p->format == ABGR8888 || p->format == XBGR8888) {
            memcpy(out,src,width*4);
        } else {
            for (int x = 0; x < width; x++) {
                uint32_t v = src[x];
                out[x] = 0xff000000u | ((v & 255) << 16) | (v & 0xff00) | ((v >> 16) & 255);
            }
        }
    }
    return sync_read(p->fd, DMA_BUF_SYNC_END);
}

static void add(ARGS, int fd, uint32_t index, uint32_t offset, uint32_t stride,
                uint32_t hi, uint32_t lo) {
    struct plane *p = wl_resource_get_user_data(resource);
    int error = -1;
    if (p->used) error = ERROR(ALREADY_USED);
    else if (index) error = ERROR(PLANE_IDX);
    else if (p->fd >= 0) error = ERROR(PLANE_SET);
    else if (hi || lo) error = ERROR(INVALID_FORMAT);
    if (error >= 0) {
        close(fd);
        wl_resource_post_error(resource, error, "expected one linear plane");
        return;
    }
    p->fd = fd;
    p->offset = offset;
    p->stride = stride;
}

static void make_buffer(ARGS, uint32_t id, int w, int h, uint32_t format, uint32_t flags) {
    struct plane *p = wl_resource_get_user_data(resource);
    int error = -1;
    if (p->used) error = ERROR(ALREADY_USED);
    else if (p->fd < 0) error = ERROR(INCOMPLETE);
    else if (w != width || h != height) error = ERROR(INVALID_DIMENSIONS);
    else if (flags || (format != ABGR8888 && (count || (format != XBGR8888 &&
             format != ARGB8888 && format != XRGB8888)))) error = ERROR(INVALID_FORMAT);
    if (error >= 0) {
        wl_resource_post_error(resource, error, "unsupported buffer parameters");
        return;
    }
    p->used = 1;
    p->format = format;
    uint64_t end = p->offset + (uint64_t)(h-1)*p->stride + w*4;
    off_t bytes = lseek(p->fd, 0, SEEK_END);
    if ((p->offset | p->stride) % 4 || bytes < 0 || end > (uint64_t)bytes || end > 64*1024*1024 || p->stride < (unsigned)w*4) {
        wl_resource_post_error(resource, ERROR(OUT_OF_BOUNDS), "plane outside allocation");
        return;
    }
    p->slot = -1;
    if (count) {
        struct stat info;
        if (fstat(p->fd, &info) || p->offset || p->stride != (unsigned)w*4) goto failed;
        for (int i = 0; i < count; i++)
            if (info.st_dev == identity[i].st_dev && info.st_ino == identity[i].st_ino)
                p->slot = i;
        if (p->slot < 0) goto failed;
    } else {
        // Verify DMA-BUF sync before mapping. Never access a client-provided plain file.
        if (lseek(p->fd, 0, SEEK_SET) < 0 || sync_read(p->fd, DMA_BUF_SYNC_START) ||
            sync_read(p->fd, DMA_BUF_SYNC_END)) goto failed;
        void *base = mmap(NULL, end, PROT_READ, MAP_SHARED, p->fd, 0);
        if (base == MAP_FAILED) goto failed;
        p->base = base;
        p->length = end;
    }
    struct plane *storage = malloc(sizeof(*storage));
    if (!storage) { wl_client_post_no_memory(client); return; }
    struct wl_resource *r = wl_resource_create(client, &wl_buffer_interface, 1, id);
    if (!r) { free(storage); wl_client_post_no_memory(client); return; }
    *storage = *p;
    p->fd = -1;
    p->base = NULL;
    wl_resource_set_implementation(r, &buffer_ops, storage, dispose);
    if (!id) zwp_linux_buffer_params_v1_send_created(resource, r);
    return;
failed:
    if (id) wl_resource_post_error(resource, ERROR(INVALID_WL_BUFFER), "DMA-BUF import failed");
    else zwp_linux_buffer_params_v1_send_failed(resource);
}

static void create(ARGS, int w, int h, uint32_t fmt, uint32_t flags) {
    make_buffer(client, resource, 0, w, h, fmt, flags);
}
static const struct zwp_linux_buffer_params_v1_interface params_ops = {
    .destroy=destroy, .add=add, .create=create, .create_immed=make_buffer
};
static void params(ARGS, uint32_t id) {
    struct plane *p = calloc(1, sizeof(*p));
    if (!p) { wl_client_post_no_memory(client); return; }
    p->fd = -1;
    struct wl_resource *r = wl_resource_create(client, &zwp_linux_buffer_params_v1_interface,
                                               wl_resource_get_version(resource), id);
    if (!r) { free(p); wl_client_post_no_memory(client); return; }
    wl_resource_set_implementation(r, &params_ops, p, dispose);
}
static int table_fd;
static uint64_t render_device;
static const struct zwp_linux_dmabuf_feedback_v1_interface feedback_ops = {.destroy=destroy};
static void feedback(ARGS, uint32_t id) {
    struct wl_resource *f = wl_resource_create(client, &zwp_linux_dmabuf_feedback_v1_interface, 4, id);
    if (!f) { wl_client_post_no_memory(client); return; }
    wl_resource_set_implementation(f, &feedback_ops, NULL, NULL);
    uint16_t indices[] = {0,1,2,3};
    struct wl_array dev = {sizeof(render_device),0,&render_device};
    struct wl_array list = {sizeof(indices),0,indices};
    zwp_linux_dmabuf_feedback_v1_send_format_table(f, table_fd, 64);
    zwp_linux_dmabuf_feedback_v1_send_main_device(f, &dev);
    zwp_linux_dmabuf_feedback_v1_send_tranche_target_device(f, &dev);
    zwp_linux_dmabuf_feedback_v1_send_tranche_flags(f, 0);
    zwp_linux_dmabuf_feedback_v1_send_tranche_formats(f, &list);
    zwp_linux_dmabuf_feedback_v1_send_tranche_done(f);
    zwp_linux_dmabuf_feedback_v1_send_done(f);
}
static void surface_feedback(ARGS, uint32_t id, struct wl_resource *surface) {
    feedback(client,resource,id);
}
static const struct zwp_linux_dmabuf_v1_interface ops = { .destroy=destroy, .create_params=params,
    .get_default_feedback=feedback, .get_surface_feedback=surface_feedback };
static void bind_dma(struct wl_client *c, void *data, uint32_t version, uint32_t id) {
    if (!*owner) *owner = c;
    if (*owner != c) { wl_client_post_implementation_error(c, "single client only"); return; }
    struct wl_resource *r = wl_resource_create(c, &zwp_linux_dmabuf_v1_interface, version, id);
    if (!r) { wl_client_post_no_memory(c); return; }
    wl_resource_set_implementation(r, &ops, NULL, NULL);
    if (version >= 4) return;
    const uint32_t formats[] = {ABGR8888, XBGR8888, ARGB8888, XRGB8888};
    for (int i = 0; i < (count ? 1 : 4); i++) {
        if (version >= 3) zwp_linux_dmabuf_v1_send_modifier(r, formats[i], 0, 0);
        else zwp_linux_dmabuf_v1_send_format(r, formats[i]);
    }
}
int publish_dma(struct wl_display *display, int w, int h, struct wl_client **client, int table, uint64_t device) {
    table_fd = table; render_device = device;
    width = w; height = h; owner = client; count = 0;
    return wl_global_create(display, &zwp_linux_dmabuf_v1_interface, device ? 4 : 3, NULL, bind_dma) != NULL;
}
