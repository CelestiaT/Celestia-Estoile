// WPS 365 libkccservice assumes that if_nameindex() always succeeds.
// Android can deny NETLINK_ROUTE enumeration even when sockets work.
// Keep the real list when available. Report loopback alone on denial.
#define _GNU_SOURCE
#include <dlfcn.h>
#include <errno.h>
#include <net/if.h>
#include <stdlib.h>
#include <string.h>

struct if_nameindex *if_nameindex(void) {
    struct if_nameindex *(*next)(void) = dlsym(RTLD_NEXT, "if_nameindex");
    if (!next) {
        errno = ENOSYS;
        return NULL;
    }
    struct if_nameindex *list = next();
    if (list || (errno != EACCES && errno != EPERM)) return list;

    // Match glibc if_freenameindex: names and the terminated array are
    // separate allocations. No shared state across threads or processes.
    list = calloc(2, sizeof(*list));
    if (!list) return NULL;
    list[0].if_name = strdup("lo");
    if (!list[0].if_name) {
        free(list);
        return NULL;
    }
    list[0].if_index = 1;
    return list;
}
