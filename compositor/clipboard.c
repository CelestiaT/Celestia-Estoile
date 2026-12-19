// Inner KWin clipboard only. stdin/stdout frames: generation and length (BE32), UTF-8.
// Generation zero pauses capture. An empty payload changes generation without
// taking ownership of KWin's selection. Never copy the primary (mouse) selection.
#define _GNU_SOURCE
#include <arpa/inet.h>
#include <errno.h>
#include <fcntl.h>
#include <poll.h>
#include <pthread.h>
#include <signal.h>
#include <stdatomic.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>
#include "control.h"

#define LIMIT (256 * 1024)
#define UTF8 "text/plain;charset=utf-8"
#define OWN "application/x-estoile-android"
static struct ext_data_control_manager_v1 *manager;
static struct ext_data_control_device_v1 *device;
static struct wl_seat *seat;
static uint32_t generation;
static int reader = -1;
static long deadline;
static size_t used;
static char incoming[LIMIT + 1];

static long millis(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return ts.tv_sec * 1000 + ts.tv_nsec / 1000000;
}

struct text { size_t size; char bytes[]; };
struct transfer { int fd; struct text *text; };
static atomic_int active;

// A slow paste target must not block selection changes or other readers.
static void *write_text(void *arg) {
    struct transfer *t = arg;
    struct pollfd p = { .fd = t->fd, .events = POLLOUT };
    long until = millis() + 3000;
    size_t pos = 0;
    while (pos < t->text->size) {
        long left = until - millis();
        if (left <= 0 || poll(&p, 1, left) <= 0) break;
        ssize_t n = write(t->fd, t->text->bytes + pos, t->text->size - pos);
        if (n > 0) pos += n;
        else if (n == 0 || (errno != EAGAIN && errno != EINTR)) break;
    }
    close(t->fd);
    free(t);
    atomic_fetch_sub(&active, 1);
    return NULL;
}

static void send_text(void *data, struct ext_data_control_source_v1 *s, const char *mime, int fd) {
    struct text *text = data;
    if (strcmp(mime, OWN) && atomic_load(&active) < 8 && fcntl(fd, F_SETFL, O_NONBLOCK) == 0) {
        struct transfer *t = malloc(sizeof(*t) + sizeof(*text) + text->size);
        if (t) {
            t->fd = fd;
            t->text = memcpy(t + 1, text, sizeof(*text) + text->size);
            pthread_t thread;
            atomic_fetch_add(&active, 1);
            if (!pthread_create(&thread, NULL, write_text, t)) {
                pthread_detach(thread);
                return;
            }
            atomic_fetch_sub(&active, 1);
            free(t);
        }
    }
    close(fd);
}

static void cancelled(void *data, struct ext_data_control_source_v1 *s) {
    ext_data_control_source_v1_destroy(s);
    free(data);
}
static const struct ext_data_control_source_v1_listener source_events = { send_text, cancelled };

static void stop_read(void) {
    if (reader >= 0) close(reader);
    reader = -1;
    used = 0;
}

static void all(int fd, void *buf, size_t count) {
    while (count) {
        ssize_t n = fd ? write(fd, buf, count) : read(fd, buf, count);
        if (n < 0 && errno == EINTR) continue;
        if (n <= 0) _exit(0);
        count -= n;
        buf = (char *)buf + n;
    }
}

static void host(void) {
    uint32_t header[2];
    all(0, header, sizeof(header));
    generation = ntohl(header[0]);
    size_t len = ntohl(header[1]);
    stop_read();
    if (!len) return;
    if (!generation || len > LIMIT) _exit(2);
    struct text *text = malloc(sizeof(*text) + len);
    if (!text) _exit(2);
    text->size = len;
    all(0, text->bytes, len);
    struct ext_data_control_source_v1 *s = ext_data_control_manager_v1_create_data_source(manager);
    ext_data_control_source_v1_add_listener(s, &source_events, text);
    ext_data_control_source_v1_offer(s, OWN);
    ext_data_control_source_v1_offer(s, UTF8);
    ext_data_control_source_v1_offer(s, "text/plain");
    ext_data_control_device_v1_set_selection(device, s);
}

struct offer { const char *mime; int skip; };
static void advertised(void *data, struct ext_data_control_offer_v1 *o, const char *mime) {
    struct offer *a = data;
    if (!strcmp(mime, OWN) || !strcmp(mime, "application/x-kde-passwordManagerHint") ||
        !strcmp(mime, "text/uri-list") || !strncmp(mime, "image/", 6)) a->skip = 1;
    if (!strcmp(mime, UTF8)) a->mime = UTF8;
    if (!a->mime && !strcmp(mime, "text/plain")) a->mime = "text/plain";
}
static const struct ext_data_control_offer_v1_listener offer_events = { advertised };
static void offered(void *data, struct ext_data_control_device_v1 *d, struct ext_data_control_offer_v1 *o) {
    struct offer *a = calloc(1, sizeof(*a));
    if (!a) _exit(2);
    ext_data_control_offer_v1_add_listener(o, &offer_events, a);
}
static void discard(void *data, struct ext_data_control_device_v1 *d, struct ext_data_control_offer_v1 *o) {
    if (!o) return;
    free(ext_data_control_offer_v1_get_user_data(o));
    ext_data_control_offer_v1_destroy(o);
}
static void selection(void *data, struct ext_data_control_device_v1 *d, struct ext_data_control_offer_v1 *o) {
    stop_read();
    if (!o) return;
    struct offer *a = ext_data_control_offer_v1_get_user_data(o);
    int fds[2];
    if (generation && a->mime && !a->skip && !pipe2(fds, O_CLOEXEC)) {
        reader = fds[0];
        deadline = millis() + 3000;
        if (fcntl(reader, F_SETFL, O_NONBLOCK) == 0)
            ext_data_control_offer_v1_receive(o, a->mime, fds[1]);
        close(fds[1]);
    }
    discard(data, d, o);
}
static void finished(void *data, struct ext_data_control_device_v1 *d) { _exit(3); }
static const struct ext_data_control_device_v1_listener device_events = { offered, selection, finished, discard };
static void global(void *data, struct wl_registry *r, uint32_t id, const char *name, uint32_t version) {
    if (!strcmp(name, "wl_seat") && !seat) seat = wl_registry_bind(r, id, &wl_seat_interface, 1);
    if (!strcmp(name, "ext_data_control_manager_v1"))
        manager = wl_registry_bind(r, id, &ext_data_control_manager_v1_interface, 1);
}
static void removed(void *data, struct wl_registry *r, uint32_t id) {}
static const struct wl_registry_listener registry_events = { global, removed };

int main(void) {
    signal(SIGPIPE, SIG_IGN);
    struct wl_display *display = wl_display_connect(NULL);
    if (!display) return 4;
    wl_registry_add_listener(wl_display_get_registry(display), &registry_events, NULL);
    if (wl_display_roundtrip(display) < 0 || !seat || !manager) return 5;
    device = ext_data_control_manager_v1_get_data_device(manager, seat);
    ext_data_control_device_v1_add_listener(device, &device_events, NULL);
    if (wl_display_roundtrip(display) < 0) return 6; // Ignore pre-existing offers.
    for (;;) {
        struct pollfd p[] = {{wl_display_get_fd(display), POLLIN, 0}, {0, POLLIN, 0}, {reader, POLLIN, 0}};
        if (wl_display_flush(display) < 0) {
            if (errno != EAGAIN) return 7;
            p[0].events |= POLLOUT;
        }
        long left = reader < 0 ? -1 : deadline - millis();
        if (reader >= 0 && left <= 0) { stop_read(); continue; }
        if (poll(p, 3, left) < 0) { if (errno == EINTR) continue; return 8; }
        if (p[0].revents & ~POLLOUT) {
            if (wl_display_dispatch(display) < 0) return 9;
            continue;
        }
        if (p[1].revents) { host(); continue; }
        if (p[2].revents) {
            ssize_t n = read(reader, incoming + used, sizeof(incoming) - used);
            if (n < 0 && (errno == EINTR || errno == EAGAIN)) continue;
            if (!n && used && !memchr(incoming, 0, used)) {
                uint32_t header[] = { htonl(generation), htonl(used) };
                all(1, header, sizeof(header));
                all(1, incoming, used);
            }
            if (n > 0) used += n;
            if (n <= 0 || used > LIMIT) stop_read();
        }
    }
}
