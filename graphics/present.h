#pragma once
#include <stdint.h>
enum { SLOTS = 3 };
void present_open(int width, int height);
void present_register(unsigned slot, int fd, uint32_t offset, uint32_t stride);
void present_wait(unsigned slot);
void present_commit(unsigned slot);
struct wl_display *present_display(void);
struct wl_surface *present_surface(void);
