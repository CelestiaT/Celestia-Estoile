// Run before NativeGuest is loaded. Like kwin_wayland_wrapper, pass the
// listening sockets to KWin. Keep the existing loader, preload and stdin.
#include <fcntl.h>
#include <limits.h>
#include <stddef.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/un.h>
#include <unistd.h>

static int listener(const char *root, const char *number, int abstract) {
    struct sockaddr_un addr = {.sun_family = AF_UNIX};
    size_t cap = sizeof addr.sun_path - abstract;
    int n = snprintf(addr.sun_path + abstract, cap, "%s/tmp/.X11-unix/X%s",
                     abstract ? "" : root, number);
    if (n < 0 || (size_t)n >= cap) return -1;
    int fd = socket(AF_UNIX, SOCK_STREAM, 0);
    if (fd < 0) return -1;
    if (bind(fd, (struct sockaddr *)&addr, offsetof(struct sockaddr_un, sun_path) + n + 1)) {
        close(fd);
        return -1;
    }
    if (listen(fd, 64)) {
        if (!abstract) unlink(addr.sun_path);
        close(fd);
        return -1;
    }
    return fd;
}

int main(int argc, char **argv) {
    const char *root = getenv("DDNATV_ROOT"), *display = getenv("DISPLAY");
    const char *init = getenv("ESTOILE_XINIT"), *hook = getenv("ESTOILE_HOOK");
    const char *auth = getenv("XAUTHORITY");
    if (argc < 3 || !root || !display || !init || !hook || !auth) return 2;
    char **cmd = calloc(argc + 14, sizeof(char *));
    if (!cmd) return 2;
    int i = 0;
    for (int j = 1; j < argc; j++) cmd[i++] = argv[j];
    int fds[] = {listener(root, display+1, 1), listener(root, display+1, 0),
                 listener(root, init+1, 0)};
    char nums[3][16];
    char marker[PATH_MAX];
    snprintf(marker, sizeof marker, "%s/run/estoile/x11-%s.ready", root, display+1);
    int ready = -1;
    if (fds[0] >= 0 && fds[1] >= 0 && fds[2] >= 0)
        ready = open(marker, O_WRONLY | O_CREAT | O_EXCL, 0600);
    if (ready >= 0) {
        close(ready);
        cmd[i++] = "--xwayland";
        for (int j = 0; j < 3; j++) {
            snprintf(nums[j], sizeof nums[j], "%d", fds[j]);
            cmd[i++] = j < 2 ? "--xwayland-fd" : "--xwayland-initfd";
            cmd[i++] = nums[j];
        }
        cmd[i++] = "--xwayland-display";
        cmd[i++] = (char *)display;
        cmd[i++] = "--xwayland-init-display";
        cmd[i++] = (char *)init;
        cmd[i++] = "--xwayland-xauthority";
        cmd[i++] = (char *)auth;
    } else {
        fprintf(stderr, "X11 listener unavailable, continuing Wayland only\n");
        for (int j = 0; j < 3; j++) if (fds[j] >= 0) {
            struct sockaddr_un addr = {0};
            socklen_t len = sizeof addr;
            if (j && !getsockname(fds[j], (struct sockaddr *)&addr, &len)) unlink(addr.sun_path);
            close(fds[j]);
        }
        unsetenv("DISPLAY");
        unsetenv("XAUTHORITY");
    }
    if (setenv("LD_PRELOAD", hook, 1)) return 2;
    unsetenv("ESTOILE_HOOK");
    execv(cmd[0], cmd);
    perror("KWin exec");
    return 1;
}
