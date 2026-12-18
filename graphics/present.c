// Debian-side Wayland producer. Buffer reuse and compositor pacing are separate.
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <wayland-client.h>
#include "present.h"
#include "xdg-shell-client-protocol.h"
#include "linux-dmabuf-v1-client-protocol.h"

#define ABGR8888 0x34324241u
#define EVENT(type) void *data, struct type *object
static struct wl_display *display;
static struct wl_compositor *compositor;
static struct wl_surface *surface;
static struct xdg_wm_base *wm;
static struct zwp_linux_dmabuf_v1 *dma;
static int width, height, configured, linear, waiting;
static unsigned presented;
static struct slot {
    struct wl_buffer *buffer;
    unsigned releases;
    int busy;
} slots[SLOTS];

static void fail(const char *why) { fprintf(stderr, "present: %s\n", why); exit(1); }
static void modifier(EVENT(zwp_linux_dmabuf_v1), uint32_t fmt, uint32_t hi, uint32_t lo) {
    if (fmt == ABGR8888 && !hi && !lo) linear = 1;
}
static void format(EVENT(zwp_linux_dmabuf_v1), uint32_t fmt) {}
static const struct zwp_linux_dmabuf_v1_listener formats = {.format=format, .modifier=modifier};
static void ping(EVENT(xdg_wm_base), uint32_t serial) { xdg_wm_base_pong(object, serial); }
static const struct xdg_wm_base_listener shell = {.ping=ping};
static void global(EVENT(wl_registry), uint32_t id, const char *type, uint32_t version) {
    if (!strcmp(type,"wl_compositor"))
        compositor = wl_registry_bind(object,id,&wl_compositor_interface,1);
    if (!strcmp(type,"xdg_wm_base")) {
        wm = wl_registry_bind(object,id,&xdg_wm_base_interface,1);
        xdg_wm_base_add_listener(wm,&shell,NULL);
    }
    if (!strcmp(type,"zwp_linux_dmabuf_v1") && version >= 3) {
        dma = wl_registry_bind(object,id,&zwp_linux_dmabuf_v1_interface,3);
        zwp_linux_dmabuf_v1_add_listener(dma,&formats,NULL);
    }
}
static const struct wl_registry_listener globals = {.global=global};
static void dimensions(EVENT(xdg_toplevel), int32_t w, int32_t h, struct wl_array *states) {
    if (w != width || h != height) fail("unexpected dimensions");
}
static void quit(EVENT(xdg_toplevel)) { exit(0); }
static const struct xdg_toplevel_listener windows = {.configure=dimensions,.close=quit};
static void configure(EVENT(xdg_surface), uint32_t serial) {
    xdg_surface_ack_configure(object,serial);
    configured = 1;
}
static const struct xdg_surface_listener roles = {.configure=configure};
static void dispatch(void) {
    if (wl_display_dispatch(display) < 0) fail("display disconnected");
}
void present_open(int w, int h) {
    width = w; height = h;
    display = wl_display_connect(NULL);
    if (!display) fail("connect");
    wl_registry_add_listener(wl_display_get_registry(display),&globals,NULL);
    if (wl_display_roundtrip(display) < 0 || !compositor || !wm || !dma ||
        wl_display_roundtrip(display) < 0 || !linear) fail("missing linear ABGR8888");
    surface = wl_compositor_create_surface(compositor);
    struct xdg_surface *role = xdg_wm_base_get_xdg_surface(wm,surface);
    xdg_surface_add_listener(role,&roles,NULL);
    struct xdg_toplevel *window = xdg_surface_get_toplevel(role);
    xdg_toplevel_add_listener(window,&windows,NULL);
    xdg_toplevel_set_title(window,"Celestia-Estoile · Turnip");
    wl_surface_commit(surface);
    while (!configured) dispatch();
    printf("linux-dmabuf v3 ABGR8888 LINEAR %dx%d\n",w,h);
}

static void released(EVENT(wl_buffer)) {
    struct slot *s = data;
    if (!s->busy) fail("duplicate release");
    s->busy = 0;
    s->releases++;
}
static const struct wl_buffer_listener buffers = {.release=released};
static void created(EVENT(zwp_linux_buffer_params_v1), struct wl_buffer *b) {
    ((struct slot *)data)->buffer = b;
}
static void failed(EVENT(zwp_linux_buffer_params_v1)) { fail("import rejected"); }
static const struct zwp_linux_buffer_params_v1_listener params = {.created=created,.failed=failed};
// A correctly sized plain file must fail asynchronously without losing the session.
static void bad_created(EVENT(zwp_linux_buffer_params_v1), struct wl_buffer *b) {
    fail("ordinary file accepted");
}
static void rejected(EVENT(zwp_linux_buffer_params_v1)) { *(int *)data = 1; }
static const struct zwp_linux_buffer_params_v1_listener negative = {
    .created=bad_created,.failed=rejected
};
static void reject_plain_file(void) {
    char path[] = "/tmp/estoile-invalid-XXXXXX";
    int fd = mkstemp(path);
    if (fd < 0 || unlink(path) || ftruncate(fd,width*height*4)) fail("negative test setup");
    int ok = 0;
    struct zwp_linux_buffer_params_v1 *p = zwp_linux_dmabuf_v1_create_params(dma);
    zwp_linux_buffer_params_v1_add_listener(p,&negative,&ok);
    zwp_linux_buffer_params_v1_add(p,fd,0,0,width*4,0,0);
    close(fd);
    zwp_linux_buffer_params_v1_create(p,width,height,ABGR8888,0);
    while (!ok) dispatch();
    zwp_linux_buffer_params_v1_destroy(p);
    puts("plain file rejected");
}

void present_register(unsigned slot, int fd, uint32_t offset, uint32_t stride) {
    if (!slot) reject_plain_file();
    struct slot *s = &slots[slot];
    struct zwp_linux_buffer_params_v1 *p = zwp_linux_dmabuf_v1_create_params(dma);
    zwp_linux_buffer_params_v1_add(p,fd,0,offset,stride,0,0);
    close(fd);
    if (!slot) {
        zwp_linux_buffer_params_v1_add_listener(p,&params,s);
        zwp_linux_buffer_params_v1_create(p,width,height,ABGR8888,0);
        while (!s->buffer) dispatch();
    } else {
        s->buffer = zwp_linux_buffer_params_v1_create_immed(p,width,height,ABGR8888,0);
    }
    wl_buffer_add_listener(s->buffer,&buffers,s);
    zwp_linux_buffer_params_v1_destroy(p);
    printf("slot %u offset=%u stride=%u\n",slot,offset,stride);
}
static void done(EVENT(wl_callback), uint32_t time) {
    waiting = 0;
    wl_callback_destroy(object);
    if (++presented % 120 == 0 && presented <= 120000)
        printf("callbacks %u releases %u %u %u\n",presented,slots[0].releases,
               slots[1].releases,slots[2].releases);
}
static const struct wl_callback_listener callbacks = {.done=done};
void present_wait(unsigned slot) {
    while (slots[slot].busy) dispatch();
}
void present_commit(unsigned slot) {
    while (waiting) dispatch();
    struct slot *s = &slots[slot];
    if (s->busy) fail("reuse before release");
    s->busy = waiting = 1;
    wl_surface_attach(surface,s->buffer,0,0);
    wl_surface_damage(surface,0,0,width,height);
    wl_callback_add_listener(wl_surface_frame(surface),&callbacks,NULL);
    wl_surface_commit(surface);
    wl_display_flush(display);
}

struct wl_display *present_display(void) { return display; }
struct wl_surface *present_surface(void) { return surface; }
