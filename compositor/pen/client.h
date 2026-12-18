// Single pen diagnostics. Subscribe on KWin's seat, never on the Android socket.
#include "tablet-client.h"
static struct zwp_tablet_manager_v2 *manager;
static struct wl_seat *inner_seat;
static int pen_down;
#define TOOL EVENT(zwp_tablet_tool_v2)
static void pen_info(TOOL, uint32_t value) {}
static void pen_id(TOOL, uint32_t hi, uint32_t lo) {}
static void pen_done(TOOL) { trace("tablet tool ready\n"); }
static void pen_remove(TOOL) { zwp_tablet_tool_v2_destroy(object); }
static void pen_in(TOOL, uint32_t serial, struct zwp_tablet_v2 *tablet, struct wl_surface *s) {
    trace("pen in\n");
}
static void pen_out(TOOL) { pen_down = pressed = pressure = 0; trace("pen out\n"); }
static void pen_tip(TOOL, uint32_t serial) { pen_down = pressed = 1; }
static void pen_up(TOOL) { pen_down = pressed = pressure = 0; }
static void pen_move(TOOL, wl_fixed_t a, wl_fixed_t b) {
    x = wl_fixed_to_int(a); y = wl_fixed_to_int(b);
}
static void pen_force(TOOL, uint32_t value) { pressure = value; }
static void pen_tilt(TOOL, wl_fixed_t a, wl_fixed_t b) {
    tilt_x = wl_fixed_to_int(a); tilt_y = wl_fixed_to_int(b);
}
static void pen_frame(TOOL, uint32_t time) {
    trace("pen %u %d %d %d %d %d %d\n", time, pen_down, x, y, pressure, tilt_x, tilt_y);
    redraw();
}
static const struct zwp_tablet_tool_v2_listener tool_ops = {
    .type=pen_info, .hardware_serial=pen_id, .hardware_id_wacom=pen_id, .capability=pen_info,
    .done=pen_done, .removed=pen_remove, .proximity_in=pen_in, .proximity_out=pen_out,
    .down=pen_tip, .up=pen_up, .motion=pen_move, .pressure=pen_force, .tilt=pen_tilt, .frame=pen_frame
};
static void tablet_text(EVENT(zwp_tablet_v2), const char *name) {}
static void tablet_id(EVENT(zwp_tablet_v2), uint32_t vid, uint32_t pid) {}
static void tablet_done(EVENT(zwp_tablet_v2)) { trace("tablet ready\n"); }
static void tablet_remove(EVENT(zwp_tablet_v2)) { zwp_tablet_v2_destroy(object); }
static const struct zwp_tablet_v2_listener tablet_ops = {
    .name=tablet_text, .path=tablet_text, .id=tablet_id, .done=tablet_done, .removed=tablet_remove
};
static void add_tool(EVENT(zwp_tablet_seat_v2), struct zwp_tablet_tool_v2 *tool) {
    zwp_tablet_tool_v2_add_listener(tool,&tool_ops,NULL);
}
static void add_tablet(EVENT(zwp_tablet_seat_v2), struct zwp_tablet_v2 *tablet) {
    zwp_tablet_v2_add_listener(tablet,&tablet_ops,NULL);
}
static const struct zwp_tablet_seat_v2_listener tablet_seat_ops = {
    .tool_added=add_tool, .tablet_added=add_tablet
};
