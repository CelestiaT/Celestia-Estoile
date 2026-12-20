// Cross-compile with guest-gcc. Run inside the WPS Flatpak runtime.
#include <errno.h>
#include <net/if.h>
#include <stdio.h>

int main(void) {
    for (int i = 0; i < 64; ++i) {
        errno = 0;
        struct if_nameindex *list = if_nameindex();
        if (!list) {
            perror("if_nameindex");
            return 1;
        }
        unsigned count = 0;
        while (list[count].if_name) ++count;
        if_freenameindex(list);
        if (!count) return 2;
        if (!i) printf("interfaces=%u\n", count);
    }
    return 0;
}
