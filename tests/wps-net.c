// Simulate glibc succeeding, being denied, or failing for an unrelated reason.
#include <stdio.h>
#include <assert.h>
#include <errno.h>
#include <net/if.h>
#include <stdlib.h>
#include <string.h>

#ifdef PROVIDER
struct if_nameindex *if_nameindex(void) {
    int cause = atoi(getenv("NET_TEST"));
    if (cause) {
        errno = cause;
        return NULL;
    }
    struct if_nameindex *list = calloc(2, sizeof(*list));
    list[0].if_name = strdup("test0");
    list[0].if_index = 42;
    return list;
}
#else
int main(void) {
    int errors[] = {0, EACCES, EPERM, ENOMEM};
    for (unsigned i = 0; i < sizeof(errors)/sizeof(errors[0]); i++) {
        char num[20];
        snprintf(num, sizeof num, "%d", errors[i]);
        setenv("NET_TEST", num, 1);
        struct if_nameindex *list = if_nameindex();
        if (errors[i] == ENOMEM) {
            assert(!list && errno == ENOMEM);
            continue;
        }
        assert(list && !list[1].if_name && !list[1].if_index);
        assert(list[0].if_index == (i ? 1 : 42));
        assert(!strcmp(list[0].if_name, i ? "lo" : "test0"));
        if_freenameindex(list);
    }
}
#endif
