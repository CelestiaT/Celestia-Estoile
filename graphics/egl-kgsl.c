// Mesa 25.0.7's EGL Wayland backend gates Kopper on a DRM render node.
// Select the no-DRM initialization only in libEGL_mesa. Gallium must keep
// hardware device selection (a global LIBGL_ALWAYS_SOFTWARE selects a CPU).
#define _GNU_SOURCE
#include <dlfcn.h>
#include <stdlib.h>
#include <string.h>

char *getenv(const char *name) {
    if (strcmp(name,"LIBGL_ALWAYS_SOFTWARE") == 0) {
        Dl_info caller;
        if (dladdr(__builtin_return_address(0), &caller) && caller.dli_fname &&
            strstr(caller.dli_fname, "/libEGL_mesa.so")) return "true";
    }
    return secure_getenv(name);
}
