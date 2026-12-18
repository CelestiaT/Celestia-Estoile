// Fixed-size, synchronized primary layer for KWin's nested Wayland backend.
// The parent is a single black pixel. KWIN_USE_OVERLAYS=0 and software
// cursors keep the desktop in the only full-sized DMA-BUF.
#include "viewporter.h"
#include "fractional-scale-v1.h"
static uint32_t preferred_scale;
static const struct wp_fractional_scale_v1_interface fractional_ops = {.destroy=destroy};
static void fractional(ARGS, uint32_t id, Resource *s) {
    Resource *r = create(client,id,&wp_fractional_scale_v1_interface,&fractional_ops,NULL);
    if (r) wp_fractional_scale_v1_send_preferred_scale(r,preferred_scale);
}
static const struct wp_fractional_scale_manager_v1_interface scales = {
    .destroy=destroy, .get_fractional_scale=fractional
};
#include "presentation-time.h"
#include "single-pixel-buffer-v1.h"
#include "pointer-constraints-unstable-v1.h"
static Resource *present, *pixel;
static uint32_t sequence;
static void position(ARGS, int32_t x, int32_t y) {}
static void noop(ARGS) {}
static const struct wl_subsurface_interface child_ops = {
    .destroy=destroy, .set_position=position, .place_above=region, .place_below=region,
    .set_sync=noop, .set_desync=noop
};
static void child(ARGS, uint32_t id, Resource *s, Resource *parent) {
    if (parent != surface || s == surface) {
        wl_client_post_implementation_error(client, "expected a direct child");
        return;
    }
    create(client,id,&wl_subsurface_interface,&child_ops,NULL);
}
static const struct wl_subcompositor_interface sub_ops = {.destroy=destroy,.get_subsurface=child};
static const struct wp_viewport_interface view_ops = {
    .destroy=destroy,.set_source=ignore_rect,.set_destination=position
};
static void view(ARGS, uint32_t id, Resource *s) {
    create(client,id,&wp_viewport_interface,&view_ops,NULL);
}
static const struct wp_viewporter_interface views = {.destroy=destroy,.get_viewport=view};
static const struct wl_buffer_interface black = {.destroy=destroy};
static void single(ARGS,uint32_t id,uint32_t r,uint32_t g,uint32_t b,uint32_t a) {
    create(client,id,&wl_buffer_interface,&black,&pixel);
}
static const struct wp_single_pixel_buffer_manager_v1_interface pixels = {
    .destroy=destroy,.create_u32_rgba_buffer=single
};
static void feedback(ARGS,Resource *s,uint32_t id) {
    create(client,id,&wp_presentation_feedback_interface,NULL,&present);
}
static const struct wp_presentation_interface timing = {.destroy=destroy,.feedback=feedback};
static void constraint(ARGS,uint32_t id,Resource *s,Resource *p,Resource *r,uint32_t life) {
    wl_client_post_implementation_error(client,"pointer capture unavailable");
}
static const struct zwp_pointer_constraints_v1_interface constraints = {
    .destroy=destroy,.lock_pointer=constraint,.confine_pointer=constraint
};
static void bind_nested(struct wl_client *c, void *data, uint32_t version, uint32_t id) {
    if (!owner) owner=c;
    const struct wl_interface *type=data;
    const void *ops = &constraints;
    if (type==&wp_fractional_scale_manager_v1_interface) ops=&scales;
    if (type==&wp_viewporter_interface) ops=&views;
    if (type==&wp_single_pixel_buffer_manager_v1_interface) ops=&pixels;
    if (type==&wp_presentation_interface) ops=&timing;
    if (type==&wl_subcompositor_interface) ops=&sub_ops;
    Resource *r=create(c,id,type,ops,NULL);
    if (r && ops==&timing) wp_presentation_send_clock_id(r,1); // CLOCK_MONOTONIC
}
static int publish_nested(void) {
    sequence=0;
    const struct wl_interface *types[]={&wp_viewporter_interface,&wp_presentation_interface,
        &wp_single_pixel_buffer_manager_v1_interface,&wl_subcompositor_interface,&zwp_pointer_constraints_v1_interface,
        &wp_fractional_scale_manager_v1_interface};
    for (size_t i=0;i<sizeof(types)/sizeof(types[0]);i++)
        if (!wl_global_create(display,types[i],1,(void *)types[i],bind_nested)) return 0;
    return 1;
}
