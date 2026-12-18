// Debian arm64 xdg-shell test pattern. Repaint only on input or configure.
#include <stdio.h>
#include <math.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <unistd.h>
#include <wayland-client.h>
#include "xdg-shell-client-protocol.h"

#define EVENT(type) void *data, struct type *object
static struct wl_compositor *compositor;
static struct wl_shm *shm;
static struct xdg_wm_base *wm;
static struct wl_surface *surface;
struct slot { struct wl_buffer *buffer; uint32_t *pixels; int busy; };
static struct slot slots[2];
static uint32_t *background;
static int w, h, x, y, dirty, pressed, pressure, tilt_x, tilt_y;
static unsigned events;
#define trace(...) do { if (events < 4096) { events++; printf(__VA_ARGS__); } } while (0)

// One pixel of coverage around each circular edge.
static uint32_t blend(uint32_t bg, uint32_t fg, float coverage) {
    if (coverage <= 0) return bg;
    if (coverage >= 1) return fg;
    uint32_t a = (uint32_t)(coverage*256), b = 256-a;
    return 0xff000000u | ((((bg&0xff00ff)*b + (fg&0xff00ff)*a)>>8)&0xff00ff)
                       | ((((bg&0xff00)*b + (fg&0xff00)*a)>>8)&0xff00);
}

static void redraw(void) {
    dirty = 1;
    // KWin can retain the current buffer until the next commit.
    struct slot *slot = &slots[slots[0].busy];
    if (slot->busy || !slot->buffer) return;
    uint32_t *pixels = slot->pixels;
    dirty = 0;
    slot->busy = 1;
    // Reuse the grid. Only the crosshair and rings change with input.
    memcpy(pixels, background, w*h*4);
    uint32_t accent = pressed ? 0xffffb765 : 0xff56ecd4;
    for (int j = 0; j < h; j++) {
        for (int i = x-1; i <= x+1; i++)
            if (i >= 0 && i < w) pixels[j*w+i] = 0xff33868e;
        if (abs(j-y) <= 1)
            for (int i = 0; i < w; i++) pixels[j*w+i] = 0xff33868e;
    }
    float radius = 46.5f + pressure * (48.f/65535.f);
    for (int j = y-112; j <= y+112; j++) {
        if (j < 0 || j >= h) continue;
        for (int i = x-112; i <= x+112; i++) {
            if (i < 0 || i >= w) continue;
            int dx = i-x, dy = j-y, r = dx*dx + dy*dy;
            uint32_t c = pixels[j*w+i];
            if (r > 113*113) continue;
            float dist = sqrtf((float)r);
            c = blend(c, 0xff41657f, 1.5f - fabsf(dist - 111.f));
            if (abs(dx) <= 1 || abs(dy) <= 1) c = 0xff33868e;
            c = blend(c, accent, 3.f - fabsf(dist - radius));
            c = blend(c, accent, 12.5f - dist);
            c = blend(c, 0xffffffff, 4.5f - dist);
            if (pressure && (tilt_x || tilt_y)) {
                int tx = dx-tilt_x, ty = dy-tilt_y;
                c = blend(c, 0xff58c8ff, 4.5f - sqrtf((float)(tx*tx+ty*ty)));
            }
            pixels[j*w+i] = c;
        }
    }
    wl_surface_attach(surface, slot->buffer, 0, 0);
    wl_surface_damage(surface, 0, 0, w, h);
    wl_surface_commit(surface);
}
static void released(EVENT(wl_buffer)) {
    ((struct slot *)data)->busy = 0;
    if (dirty) redraw();
}
static const struct wl_buffer_listener buffers = {.release=released};

static void configure(EVENT(xdg_surface), uint32_t serial) {
    xdg_surface_ack_configure(object, serial);
    if (slots[0].buffer) return;
    if (w <= 0 || h <= 0 || w > 4096 || h > 4096) exit(2);
    char path[] = "/tmp/estoile-XXXXXX";
    int fd = mkstemp(path), size = w*h*4;
    if (fd < 0 || unlink(path) || ftruncate(fd, size*2)) { perror("shm file"); exit(3); }
    uint32_t *pixels = mmap(NULL, size*2, PROT_READ|PROT_WRITE, MAP_SHARED, fd, 0);
    if (pixels == MAP_FAILED) { perror("shm map"); exit(4); }
    background = malloc(size);
    if (!background) exit(5);
    for (int j = 0; j < h; j++) {
        for (int i = 0; i < w; i++) {
            int a = i < w/2 ? i : w-1-i, b = j < h/2 ? j : h-1-j;
            uint32_t c = 0xff0c162b + (h-j)*18/h*0x010101 + i*20/w;
            if (!(i%50) || !(j%50)) c += 0x0b1014;
            if (!(i%250) || !(j%250)) c += 0x10181a;
            if ((a >= 18 && a < 22 && b >= 18 && b < 64) ||
                (b >= 18 && b < 22 && a >= 18 && a < 64))
                c = j < h/2 ? 0xff58c8ff : 0xffb392ff;
            background[j*w+i] = c;
        }
    }
    struct wl_shm_pool *pool = wl_shm_create_pool(shm, fd, size*2);
    close(fd);
    for (int i = 0; i < 2; i++) {
        slots[i].pixels = pixels + i*w*h;
        slots[i].buffer = wl_shm_pool_create_buffer(pool, i*size, w, h, w*4, WL_SHM_FORMAT_XRGB8888);
        wl_buffer_add_listener(slots[i].buffer, &buffers, &slots[i]);
    }
    wl_shm_pool_destroy(pool);
    x = w/2; y = h/2;
    printf("configured %dx%d\n", w, h);
    redraw();
}
static void dimensions(EVENT(xdg_toplevel), int32_t width, int32_t height, struct wl_array *states) {
    if (!slots[0].buffer && width > 0 && height > 0) { w = width; h = height; }
}
static void quit(EVENT(xdg_toplevel)) { exit(0); }
static void ping(EVENT(xdg_wm_base), uint32_t serial) { xdg_wm_base_pong(object, serial); }
static const struct xdg_surface_listener roles = {.configure=configure};
static const struct xdg_toplevel_listener windows = {.configure=dimensions, .close=quit};
static const struct xdg_wm_base_listener shell = {.ping=ping};

static void move(const char *kind, wl_fixed_t a, wl_fixed_t b) {
    x = wl_fixed_to_int(a); y = wl_fixed_to_int(b);
    trace("%s %d %d\n", kind, x, y);
    redraw();
}
static void down(EVENT(wl_touch), uint32_t s, uint32_t t, struct wl_surface *r,
                 int32_t id, wl_fixed_t a, wl_fixed_t b) {
    pressed = 1; move("touch", a, b);
}
static void motion(EVENT(wl_touch), uint32_t t, int32_t id, wl_fixed_t a, wl_fixed_t b) {
    move("drag", a, b);
}
static void cancel(EVENT(wl_touch)) { pressed = 0; trace("up\n"); redraw(); }
static void up(EVENT(wl_touch), uint32_t s, uint32_t t, int32_t id) { cancel(data, object); }
static void frame(EVENT(wl_touch)) {}
static const struct wl_touch_listener fingers = {
    .down=down, .up=up, .motion=motion, .frame=frame, .cancel=cancel
};
static void enter(EVENT(wl_pointer), uint32_t s, struct wl_surface *r, wl_fixed_t a, wl_fixed_t b) {}
static void point(EVENT(wl_pointer), uint32_t t, wl_fixed_t a, wl_fixed_t b) { move("pointer", a, b); }
static void button(EVENT(wl_pointer), uint32_t s, uint32_t t, uint32_t code, uint32_t state) {
    pressed = state;
    trace("button %u %u\n", code, state);
    redraw();
}
static void leave(EVENT(wl_pointer), uint32_t s, struct wl_surface *r) {}
static void axis(EVENT(wl_pointer), uint32_t t, uint32_t a, wl_fixed_t value) {}
static const struct wl_pointer_listener mouse = {.enter=enter, .leave=leave, .axis=axis, .motion=point, .button=button};
static void map(EVENT(wl_keyboard), uint32_t format, int32_t fd, uint32_t size) { close(fd); }
static void focus(EVENT(wl_keyboard), uint32_t s, struct wl_surface *r, struct wl_array *keys) {}
static void key(EVENT(wl_keyboard), uint32_t s, uint32_t t, uint32_t code, uint32_t state) {
    if (!state) return;
    switch (code) {
        case 103: y -= 25; break;
        case 108: y += 25; break;
        case 105: x -= 25; break;
        case 106: x += 25; break;
        case 57: x = w/2; y = h/2; break;
        default: return;
    }
    x = x < 0 ? 0 : x >= w ? w-1 : x;
    y = y < 0 ? 0 : y >= h ? h-1 : y;
    trace("key %d %d\n", x, y);
    redraw();
}
static void keyleave(EVENT(wl_keyboard), uint32_t s, struct wl_surface *r) {}
static void mods(EVENT(wl_keyboard), uint32_t s, uint32_t a, uint32_t b, uint32_t c, uint32_t d) {}
static const struct wl_keyboard_listener keys = {.keymap=map, .enter=focus, .key=key, .leave=keyleave, .modifiers=mods};
static void capabilities(EVENT(wl_seat), uint32_t caps) {
    if (caps & WL_SEAT_CAPABILITY_TOUCH) wl_touch_add_listener(wl_seat_get_touch(object), &fingers, NULL);
    if (caps & WL_SEAT_CAPABILITY_POINTER) wl_pointer_add_listener(wl_seat_get_pointer(object), &mouse, NULL);
    if (caps & WL_SEAT_CAPABILITY_KEYBOARD) wl_keyboard_add_listener(wl_seat_get_keyboard(object), &keys, NULL);
}
static const struct wl_seat_listener seat = {.capabilities=capabilities};
#include "pen/client.h"
#define BIND(type) wl_registry_bind(object, name, &type##_interface, 1)
static void global(EVENT(wl_registry), uint32_t name, const char *type, uint32_t version) {
    if (!strcmp(type, "wl_compositor")) compositor = BIND(wl_compositor);
    if (!strcmp(type, "wl_shm")) shm = BIND(wl_shm);
    if (!strcmp(type, "xdg_wm_base")) wm = BIND(xdg_wm_base);
    if (!strcmp(type, "wl_seat")) {
        inner_seat = BIND(wl_seat);
        wl_seat_add_listener(inner_seat, &seat, NULL);
    }
    if (!strcmp(type, "zwp_tablet_manager_v2")) manager = BIND(zwp_tablet_manager_v2);
}
static const struct wl_registry_listener globals = {.global=global};

int main(void) {
    setbuf(stdout, NULL);
    struct wl_display *d = wl_display_connect(NULL);
    if (!d) { perror("wayland-0"); return 1; }
    wl_registry_add_listener(wl_display_get_registry(d), &globals, NULL);
    if (wl_display_roundtrip(d) < 0 || !compositor || !shm || !wm) return 2;
    xdg_wm_base_add_listener(wm, &shell, NULL);
    surface = wl_compositor_create_surface(compositor);
    struct xdg_surface *role = xdg_wm_base_get_xdg_surface(wm, surface);
    xdg_surface_add_listener(role, &roles, NULL);
    struct xdg_toplevel *window = xdg_surface_get_toplevel(role);
    xdg_toplevel_add_listener(window, &windows, NULL);
    xdg_toplevel_set_title(window, "Celestia-Estoile");
    if (getenv("ESTOILE_NESTED")) {
        if (manager && inner_seat) {
            struct zwp_tablet_seat_v2 *ts = zwp_tablet_manager_v2_get_tablet_seat(manager, inner_seat);
            zwp_tablet_seat_v2_add_listener(ts, &tablet_seat_ops, NULL);
        }
        w = 1280; h = 800;
        xdg_toplevel_set_fullscreen(window,NULL);
    }
    wl_surface_commit(surface);
    while (wl_display_dispatch(d) >= 0) {}
    return 1;
}
