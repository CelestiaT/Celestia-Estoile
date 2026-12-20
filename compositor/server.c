// Single-window protocol probe. Only the Wayland worker calls these functions.
#include <jni.h>
#include <sys/file.h>
extern int *__errno(void); // Bionic errno accessor (built with cross glibc headers).
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <time.h>
#include "dmabuf.h"
#include <wayland-server.h>
#include "xdg-shell-server-protocol.h"

#define JNI(name) JNIEXPORT jint JNICALL Java_org_celestia_estoile_WaylandBridge_##name
#define ARGS struct wl_client *client, struct wl_resource *resource
typedef struct wl_resource Resource;
static struct wl_display *display;
static struct wl_client *owner;
static Resource *surface, *xdg, *top, *pointer, *touch, *keyboard, *buffer;
static struct wl_listener gone, in_use;
static int nested, swap_rb, pixels_updated;
static jlong transfer_ns;
// Instrumentation only. Sample the same owned DMA-BUF twice before release.
static int audit_frames, late_frames;
// Use the same BSD lock as the guest's util-linux flock, not a POSIX record lock.
JNI(tryMaintenanceLock)(JNIEnv *e, jobject self, jint fd) {
    return flock(fd, LOCK_EX | LOCK_NB) == 0 ? 0 : *__errno();
}
JNI(auditFrames)(JNIEnv *e, jobject self, jboolean enable) {
    int result = late_frames;
    late_frames = 0;
    audit_frames = enable;
    return result;
}
static struct wl_event_source *wake;
static jlong nanos(void) {
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return (jlong)t.tv_sec*1000000000 + t.tv_nsec;
}
static int drain(int fd, uint32_t mask, void *data) {
    char bytes[256];
    if (mask & WL_EVENT_READABLE) (void)read(fd, bytes, sizeof(bytes));
    return 0;
}
JNI(watchInput)(JNIEnv *e, jobject self, jint fd) {
    if (wake) wl_event_source_remove(wake);
    wake = fd < 0 ? NULL : wl_event_loop_add_fd(wl_display_get_event_loop(display), fd, WL_EVENT_READABLE, drain, NULL);
    return fd < 0 || wake ? 0 : -1;
}
JNI(swapChannels)(JNIEnv *e, jobject self) { return swap_rb; }
JNI(updatedPixels)(JNIEnv *e, jobject self) { return pixels_updated; }
JNIEXPORT jlong JNICALL Java_org_celestia_estoile_WaylandBridge_transferNs(JNIEnv *e, jobject self) {
    return transfer_ns;
}
static int logical_width;
static void geometry(ARGS, int32_t x, int32_t y, int32_t w, int32_t h) {
    if (nested && w > 0 && h > 0) logical_width = w;
}
JNI(logicalWidth)(JNIEnv *e, jobject self) { return logical_width; }
static Resource *sampling, *cursor;
static int width, height, keyfd, configured, dirty, focused;
static uint32_t serial;
static int last_kind;
// Valid only for the duration of step().
static JNIEnv *env;
static jobject bitmap;
extern int AndroidBitmap_lockPixels(JNIEnv *, jobject, void **);
extern int AndroidBitmap_unlockPixels(JNIEnv *, jobject);


static void drop(Resource *r) {
    Resource **slot = wl_resource_get_user_data(r);
    if (slot) *slot = NULL;
}

static Resource *make_version(struct wl_client *client, uint32_t id, const struct wl_interface *type,
                        const void *impl, Resource **slot, int version) {
    if (client != owner || (slot && *slot)) {
        wl_client_post_implementation_error(client, "unexpected duplicate or foreign %s", type->name);
        return NULL;
    }
    Resource *r = wl_resource_create(client, type, version, id);
    if (!r) {
        wl_client_post_no_memory(client);
        return NULL;
    }
    if (slot) *slot = r;
    wl_resource_set_implementation(r, impl, slot, drop);
    return r;
}

static Resource *create(struct wl_client *client, uint32_t id, const struct wl_interface *type,
                        const void *impl, Resource **slot) {
    return make_version(client,id,type,impl,slot,1);
}
static void destroy(ARGS) { wl_resource_destroy(resource); }
static void forget(struct wl_listener *listener, void *data) {
    if (buffer) wl_list_remove(&gone.link);
    buffer = NULL;
}
static void end_sampling(struct wl_listener *listener, void *data) {
    if (sampling) wl_list_remove(&in_use.link);
    sampling = NULL;
}
JNI(registerSlot)(JNIEnv *e, jobject self, jint slot, jint fd) {
    return register_slot(slot, fd);
}
JNI(release)(JNIEnv *e, jobject self) {
    if (sampling) wl_buffer_send_release(sampling);
    end_sampling(NULL, NULL);
    return 0;
}
static void region(ARGS, Resource *r);
static void ignore_rect(ARGS, int32_t x, int32_t y, int32_t w, int32_t h);
// KWin can submit more than one frame during a single dispatch. Requests
// belong to the next parent commit, even across separate dispatch calls.
static struct wl_list pending_frames, pending_feedback, frames, feedbacks;

static void unlink_request(Resource *r) {
    wl_list_remove(wl_resource_get_link(r));
}
static void enqueue(struct wl_client *client, uint32_t id, const struct wl_interface *type,
                    struct wl_list *queue) {
    Resource *r = create(client, id, type, NULL, NULL);
    if (!r) return;
    wl_resource_set_destructor(r, unlink_request);
    wl_list_insert(queue->prev, wl_resource_get_link(r));
}
static void append_requests(struct wl_list *dst, struct wl_list *src) {
    wl_list_insert_list(dst->prev, src);
    wl_list_init(src);
}
#include "nested68.h"
static void attach(ARGS, Resource *next, int32_t x, int32_t y) {
    if (nested && (!next || next == pixel)) {
        if (next) wl_buffer_send_release(next);
        return;
    }
    if (resource == cursor) {
        // Android owns the visible pointer. Never retain a nested cursor image.
        if (next) wl_buffer_send_release(next);
        return;
    }
    forget(NULL, NULL);
    buffer = next;
    if (buffer) wl_resource_add_destroy_listener(buffer, &gone);
}
// Retain the pixel bounds of the damage until the parent commits.
// Always initialize the whole target on its first frame.
static int left, right, upper, lower, have_frame;
static int pending_scale, current_scale;
static void ignore_rect(ARGS, int32_t x, int32_t y, int32_t w, int32_t h) {}
static void damage(ARGS, int32_t x, int32_t y, int32_t w, int32_t h) {
    if ((!nested && resource != surface) || w <= 0 || h <= 0 || x >= width || y >= height) return;
    int64_t x2 = (int64_t)x + w, y2 = (int64_t)y + h;
    if (x2 <= 0 || y2 <= 0) return;
    if (x < left) left = x < 0 ? 0 : x;
    if (y < upper) upper = y < 0 ? 0 : y;
    if (x2 > right) right = x2 > width ? width : (int)x2;
    if (y2 > lower) lower = y2 > height ? height : (int)y2;
}
static void surface_damage(ARGS, int32_t x, int32_t y, int32_t w, int32_t h) {
    // Only damage_buffer has pixel coordinates on KWin's scaled subsurface.
    if (!nested) damage(client,resource,x,y,w,h);
}
static void frame(ARGS, uint32_t id) {
    if (resource == cursor) {
        Resource *r = create(client,id,&wl_callback_interface,NULL,NULL);
        if (r) { wl_callback_send_done(r,0); wl_resource_destroy(r); }
        return;
    }
    enqueue(client, id, &wl_callback_interface, &pending_frames);
}
static uint32_t next_serial(void) { return wl_display_next_serial(display); }

// Nested KWin forwards the host pointer frame to tablet/Qt clients.
static void pointer_frame(void) {
    if (wl_resource_get_version(pointer) >= WL_POINTER_FRAME_SINCE_VERSION)
        wl_pointer_send_frame(pointer);
}
static void commit(ARGS) {
    if (resource == cursor || (nested && resource != surface)) return;
    struct wl_array empty = {0};
    if (!serial && top && xdg) {
        serial = next_serial();
        xdg_toplevel_send_configure(top, (width*120 + preferred_scale/2)/preferred_scale,
                                    (height*120 + preferred_scale/2)/preferred_scale, &empty);
        xdg_surface_send_configure(xdg, serial);
    }
    // This host displays one fixed-size output in physical pixels. KWin
    // keeps the mode-sized buffer and rounds its logical scale up for wl_surface.
    if (current_scale != pending_scale) have_frame = 0;
    current_scale = pending_scale;
    if (buffer) {
        struct wl_shm_buffer *b = wl_shm_buffer_get(buffer);
        if (!configured || (b && (wl_shm_buffer_get_width(b) != width ||
            wl_shm_buffer_get_height(b) != height || wl_shm_buffer_get_stride(b) != width*4 ||
            (wl_shm_buffer_get_format(b) != WL_SHM_FORMAT_XRGB8888 &&
             wl_shm_buffer_get_format(b) != WL_SHM_FORMAT_ARGB8888)))) {
            wl_client_post_implementation_error(client, "expected configured XRGB8888 frame");
            return;
        }
        jlong start = nanos();
        pixels_updated = width * height;
        int slot = dma_slot(buffer);
        last_kind = b ? 1 : slot < 0 ? 2 : 3;
        if (slot >= 0) {
            if (sampling) {
                wl_client_post_implementation_error(client, "pending texture read");
                return;
            }
            sampling = buffer;
            in_use.notify = end_sampling;
            wl_resource_add_destroy_listener(sampling, &in_use);
            forget(NULL, NULL);
            dirty = 2 + slot;
        } else if (nested && !bitmap && !b) {
            if (!have_frame || left >= right || upper >= lower) {
                left = upper = 0;
                right = width;
                lower = height;
            }
            pixels_updated = (right-left)*(lower-upper);
            if (upload_dma(buffer,left,upper,right-left,lower-upper,&swap_rb)) {
                wl_client_post_implementation_error(client, "DMA-BUF texture upload failed");
                return;
            }
            wl_buffer_send_release(buffer);
            forget(NULL, NULL);
            dirty = 1;
        } else {
            void *out;
            if (!bitmap || AndroidBitmap_lockPixels(env, bitmap, &out)) {
                wl_client_post_implementation_error(client, "bitmap lock failed");
                return;
            }
            if (!b) {
                if (copy_dma(buffer, out)) {
                    AndroidBitmap_unlockPixels(env, bitmap);
                    wl_client_post_implementation_error(client, "DMA-BUF read failed");
                    return;
                }
                if (audit_frames) {
                    const size_t size = (size_t)width * height * 4;
                    void *second = malloc(size);
                    usleep(4000);
                    if (!second || copy_dma(buffer, second)) {
                        free(second);
                        AndroidBitmap_unlockPixels(env, bitmap);
                        wl_client_post_implementation_error(client, "DMA-BUF verification failed");
                        return;
                    }
                    if (memcmp(out, second, size)) ++late_frames;
                    free(second);
                }
            } else {
                wl_shm_buffer_begin_access(b);
                const uint32_t *src = wl_shm_buffer_get_data(b);
                uint32_t *restrict dst = out;
                // Wayland XRGB8888 (little-endian BGRA) to Android RGBA_8888.
                if (!have_frame || current_scale != 1 || left >= right || upper >= lower) {
                    left = upper = 0;
                    right = width;
                    lower = height;
                }
                for (int y = upper; y < lower; ++y) {
                    for (int i = y * width + left; i < y * width + right; ++i) {
                        uint32_t v = src[i];
                        dst[i] = 0xff000000u | ((v & 255) << 16) | (v & 0xff00) | ((v >> 16) & 255);
                    }
                }
                wl_shm_buffer_end_access(b);
            }
            AndroidBitmap_unlockPixels(env, bitmap);
            wl_buffer_send_release(buffer);
            forget(NULL, NULL);
            dirty = 1;
        }
        transfer_ns = nanos() - start;
        if (!focused) {
            if (pointer) {
                wl_pointer_send_enter(pointer, next_serial(), surface, 0, 0);
                pointer_frame();
            }
            if (keyboard) wl_keyboard_send_enter(keyboard, next_serial(), surface, &empty);
            focused = 1;
        }
    }
    if (dirty) have_frame = last_kind == 1 || (nested && !bitmap);
    left = width; upper = height;
    right = lower = 0;
    append_requests(&frames, &pending_frames);
    // Only the latest submitted image will be shown by the Android host.
    if (!wl_list_empty(&pending_feedback)) {
        while (!wl_list_empty(&feedbacks)) {
            Resource *old = wl_resource_from_link(feedbacks.next);
            wp_presentation_feedback_send_discarded(old);
            wl_resource_destroy(old);
        }
        append_requests(&feedbacks, &pending_feedback);
    }
}
static void region(ARGS, Resource *r) {}
static void scale(ARGS, int32_t value) {
    if (value <= 0) {
        wl_resource_post_error(resource, WL_SURFACE_ERROR_INVALID_SCALE, "nonpositive scale");
    } else if (resource == surface) {
        pending_scale = value;
    }
}
static void transform(ARGS, int32_t value) {
    if (value != WL_OUTPUT_TRANSFORM_NORMAL)
        wl_resource_post_error(resource, WL_SURFACE_ERROR_INVALID_TRANSFORM, "fixed landscape");
}
static const struct wl_region_interface region_ops = { .destroy=destroy, .add=ignore_rect, .subtract=ignore_rect };
static void make_region(ARGS, uint32_t id) {
    create(client,id,&wl_region_interface,&region_ops,NULL);
}
static const struct wl_surface_interface surface_ops = {
    .destroy=destroy, .attach=attach, .damage=surface_damage, .frame=frame, .commit=commit,
    .set_opaque_region=region, .set_input_region=region, .damage_buffer=damage,
    .set_buffer_scale=scale, .set_buffer_transform=transform
};
static void make_surface(ARGS, uint32_t id) {
    make_version(client,id,&wl_surface_interface,&surface_ops,surface ? (nested ? NULL : &cursor) : &surface,
                 wl_resource_get_version(resource));
}
static const struct wl_compositor_interface compositor_ops = {.create_surface=make_surface,.create_region=make_region};

static void title(ARGS, const char *s) {}
static const struct xdg_toplevel_interface top_ops = {
    .destroy=destroy, .set_title=title, .set_app_id=title,
    .set_fullscreen=region, .unset_fullscreen=noop, .set_max_size=position, .set_min_size=position
};
static void toplevel(ARGS, uint32_t id) {
    create(client, id, &xdg_toplevel_interface, &top_ops, &top);
}
static void ack(ARGS, uint32_t value) { configured = serial && serial == value; }
static const struct xdg_surface_interface xdg_ops = {
    .destroy=destroy, .get_toplevel=toplevel, .ack_configure=ack, .set_window_geometry=geometry
};
static void role(ARGS, uint32_t id, Resource *r) {
    if (r != surface) wl_client_post_implementation_error(client, "unknown surface");
    else create(client, id, &xdg_surface_interface, &xdg_ops, &xdg);
}
static const struct xdg_wm_base_interface wm_ops = {.destroy=destroy, .get_xdg_surface=role};
static void set_cursor(ARGS, uint32_t s, Resource *r, int32_t x, int32_t y) {}
static const struct wl_pointer_interface pointer_ops = {.set_cursor=set_cursor, .release=destroy};
static const struct wl_touch_interface touch_ops = {.release=destroy};
static const struct wl_keyboard_interface keyboard_ops = {.release=destroy};
static void get_pointer(ARGS, uint32_t id) {
    make_version(client, id, &wl_pointer_interface, &pointer_ops, &pointer, wl_resource_get_version(resource));
}
static void get_touch(ARGS, uint32_t id) {
    make_version(client, id, &wl_touch_interface, &touch_ops, &touch, wl_resource_get_version(resource));
}
static void get_keyboard(ARGS, uint32_t id) {
    if (make_version(client, id, &wl_keyboard_interface, &keyboard_ops, &keyboard, wl_resource_get_version(resource))) {
        wl_keyboard_send_keymap(keyboard, WL_KEYBOARD_KEYMAP_FORMAT_NO_KEYMAP, keyfd, 0);
        if (wl_resource_get_version(keyboard) >= 4) wl_keyboard_send_repeat_info(keyboard, 0, 0);
    }
}
static const struct wl_seat_interface seat_ops = {
    .get_pointer=get_pointer, .get_touch=get_touch, .get_keyboard=get_keyboard, .release=destroy
};
static void bind_global(struct wl_client *client, void *data, uint32_t version, uint32_t id) {
    if (!owner) owner = client;
    if (data == &wl_seat_interface) {
        Resource *seat = make_version(client, id, data, &seat_ops, NULL, version);
        if (seat && version >= 2) wl_seat_send_name(seat, "estoile");
        if (seat) wl_seat_send_capabilities(seat, WL_SEAT_CAPABILITY_POINTER |
            WL_SEAT_CAPABILITY_KEYBOARD | WL_SEAT_CAPABILITY_TOUCH);
    } else make_version(client, id, data, data == &wl_compositor_interface ?
                  (const void *)&compositor_ops : (const void *)&wm_ops, NULL, version);
}
static int publish(const struct wl_interface *type) {
    return wl_global_create(display, type, type == &wl_compositor_interface ? 4 : type == &wl_seat_interface ? 5 : 1, (void *)type, bind_global) != NULL;
}
JNI(close)(JNIEnv *e, jobject self) {
    if (display) {
        if (wake) wl_event_source_remove(wake);
        wake = NULL;
        forget(NULL, NULL);
        end_sampling(NULL, NULL);
        wl_display_destroy_clients(display);
        wl_display_destroy(display);
    }
    display = NULL;
    owner = NULL;
    return 0;
}
JNI(open)(JNIEnv *e, jobject self, jstring path, jint w, jint h, jint fd, jlong device, jint scale120) {
    preferred_scale = scale120;
    audit_frames = late_frames = 0;
    nested = device != 0; logical_width = w;
    width = w; height = h; keyfd = fd;
    left = width; upper = height; right = lower = 0;
    current_scale = pending_scale = 1;
    serial = configured = focused = have_frame = 0;
    wl_list_init(&pending_frames);
    wl_list_init(&pending_feedback);
    wl_list_init(&frames);
    wl_list_init(&feedbacks);
    gone.notify = forget;
    display = wl_display_create();
    if (!display || wl_display_init_shm(display) || !publish(&wl_compositor_interface) ||
        !publish(&xdg_wm_base_interface) || !publish(&wl_seat_interface) ||
        (nested && !publish_nested()) || !publish_dma(display, w, h, &owner, fd, device)) return -1;
    const char *name = (*e)->GetStringUTFChars(e, path, NULL);
    if (!name) return -1;
    int result = wl_display_add_socket(display, name);
    (*e)->ReleaseStringUTFChars(e, path, name);
    return result;
}
JNI(step)(JNIEnv *e, jobject self, jobject dst, jint time, jint timeout) {
    // The previous frame has been submitted to Android before the next step.
    if (!wl_list_empty(&feedbacks)) {
        // wp_presentation uses CLOCK_MONOTONIC, not wl_callback's wrapping
        // 32-bit millisecond timestamp. Keep sub-millisecond scheduling data.
        uint64_t stamp = nanos();
        uint64_t sec = stamp / 1000000000;
        ++sequence;
        while (!wl_list_empty(&feedbacks)) {
            Resource *present = wl_resource_from_link(feedbacks.next);
            wp_presentation_feedback_send_presented(present,sec >> 32,(uint32_t)sec,stamp % 1000000000,
                                                   16666667,0,sequence,0);
            wl_resource_destroy(present);
        }
    }
    while (!wl_list_empty(&frames)) {
        Resource *callback = wl_resource_from_link(frames.next);
        wl_callback_send_done(callback, time);
        wl_resource_destroy(callback);
    }
    env = e; bitmap = dst; dirty = 0;
    wl_display_flush_clients(display);
    int rc = wl_event_loop_dispatch(wl_display_get_event_loop(display), timeout);
    bitmap = NULL; env = NULL;
    wl_display_flush_clients(display);
    return rc < 0 ? -1 : dirty;
}
JNI(bufferType)(JNIEnv *e, jobject self) { return last_kind; }
JNI(input)(JNIEnv *e, jobject self, jint kind, jint x, jint y, jint code, jint time, jboolean end_frame) {
    if (!focused || !surface) return 0;
    wl_fixed_t fx = wl_fixed_from_int(x), fy = wl_fixed_from_int(y);
    if (touch && kind <= 3) {
        if (kind == 0) wl_touch_send_down(touch, next_serial(), time, surface, code, fx, fy);
        if (kind == 1) wl_touch_send_motion(touch, time, code, fx, fy);
        if (kind == 2) wl_touch_send_up(touch, next_serial(), time, code);
        if (kind == 3) wl_touch_send_cancel(touch);
        else if (end_frame) wl_touch_send_frame(touch);
    }
    if (pointer && kind >= 4 && kind <= 6) {
        wl_pointer_send_motion(pointer, time, fx, fy);
        pointer_frame();
        if (kind != 4) {
            wl_pointer_send_button(pointer, next_serial(), time, code, kind == 5);
            pointer_frame();
        }
    }
    if (pointer && (kind == 9 || kind == 10) && code) {
        uint32_t axis = kind == 9 ? WL_POINTER_AXIS_VERTICAL_SCROLL : WL_POINTER_AXIS_HORIZONTAL_SCROLL;
        if (wl_resource_get_version(pointer) >= WL_POINTER_AXIS_SOURCE_SINCE_VERSION) {
            wl_pointer_send_axis_source(pointer, WL_POINTER_AXIS_SOURCE_WHEEL);
            if (code % 2560 == 0) wl_pointer_send_axis_discrete(pointer, axis, code / 2560);
        }
        wl_pointer_send_axis(pointer, time, axis, code);
        pointer_frame();
    }
    if (keyboard && (kind == 7 || kind == 8))
        wl_keyboard_send_key(keyboard, next_serial(), time, code, kind == 7);
    return 0;
}
