#define _GNU_SOURCE
#include <sys/stat.h>
#include <errno.h>
#include <stdio.h>
#include <fcntl.h>
#include <dlfcn.h>
#include <unistd.h>

// Flatpak's libglnx calls statx(fd, "", AT_EMPTY_PATH, ...) to identify mounts.
// Android 5.4 reports mnt_id via procfs only. Never synthesize unique IDs.
int statx(int fd, const char *path, int flags, unsigned mask, struct statx *out) {
    int (*next)(int,const char*,int,unsigned,struct statx*) = dlsym(RTLD_NEXT,"statx");
    int ret = next(fd,path,flags,mask,out);
    if (ret || fd < 0 || !(flags & AT_EMPTY_PATH) || !path || path[0] ||
        !(mask & STATX_MNT_ID) || (out->stx_mask & STATX_MNT_ID)) return ret;
    int saved = errno;
    char file[96], line[128];
    snprintf(file,sizeof file,"/proc/self/fdinfo/%d",fd);
    FILE *f = fopen(file,"re");
    if (f) {
        unsigned long long id;
        while (fgets(line,sizeof line,f))
            if (sscanf(line,"mnt_id: %llu",&id)==1) {
                out->stx_mnt_id=id;
                out->stx_mask |= STATX_MNT_ID;
                break;
            }
        fclose(f);
    }
    errno = saved;
    return ret;
}

// libglnx calls syscall(SYS_open_tree) directly. On Android that opens
// Android's / even with NativeGuest loaded. Request libglnx's openat walk.
#include <sys/syscall.h>
#include <stdarg.h>
long syscall(long n, ...) {
    // NativeGuest forwards raw syscall calls here via RTLD_NEXT.
    if (n == SYS_open_tree) {
        errno = ENOSYS;
        return -1;
    }
    long (*next)(long,...) = dlsym(RTLD_NEXT, "syscall");
    va_list args;
    va_start(args,n);
    unsigned long a[6];
    for (int i=0; i<6; i++) a[i]=va_arg(args,unsigned long);
    va_end(args);
    return next(n,a[0],a[1],a[2],a[3],a[4],a[5]);
}
