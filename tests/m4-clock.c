// Only for the disposable QEMU guest. Leave monotonic timers untouched.
#include <time.h>
#include <unistd.h>
#include <sys/syscall.h>

int clock_gettime(clockid_t clock, struct timespec *ts) {
    int status = syscall(SYS_clock_gettime, clock, ts);
    if (!status && clock == CLOCK_REALTIME) ts->tv_sec = 1798761600; // 2027-01-01 UTC
    return status;
}

time_t time(time_t *out) {
    time_t now = 1798761600;
    if (out) *out = now;
    return now;
}
