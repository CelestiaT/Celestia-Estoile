#pragma once
#include <wayland-server.h>
#include <stdint.h>

int publish_dma(struct wl_display *display, int width, int height, struct wl_client **owner, int table, uint64_t device);
int copy_dma(struct wl_resource *buffer, void *pixels);
int register_slot(int slot, int fd);
int dma_slot(struct wl_resource *buffer);
int upload_dma(struct wl_resource *buffer, int x, int y, int w, int h, int *swap);
