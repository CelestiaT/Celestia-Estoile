#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <pthread.h>
#include <stdio.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/socket.h>
#include <sys/un.h>
#include <unistd.h>

#define REQUIRE(expr) do { if (!(expr)) { perror(#expr); return 1; } } while (0)

static void *write_message(void *arg) {
    int fd = *(int *)arg;
    return write(fd, "ok", 2) == 2 ? NULL : arg;
}

int main(int argc, char **argv) {
    if (argc == 2 && !strcmp(argv[1], "kgsl")) {
        int gpu = open("/dev/kgsl-3d0", O_RDWR | O_CLOEXEC);
        if (gpu < 0) {
            printf("KGSL open failed: %s\n", strerror(errno));
        } else {
            close(gpu);
            puts("KGSL O_RDWR OK");
        }
        return 0;
    }
    char name[40];
    snprintf(name, sizeof(name), "/estoile-%ld", (long)getpid());
    int mem = shm_open(name, O_RDWR | O_CREAT | O_EXCL, 0600);
    REQUIRE(mem >= 0);
    REQUIRE(shm_unlink(name) == 0);
    REQUIRE(ftruncate(mem, 4096) == 0);
    char *buf = mmap(NULL, 4096, PROT_READ | PROT_WRITE, MAP_SHARED, mem, 0);
    REQUIRE(buf != MAP_FAILED);
    close(mem);

    struct sockaddr_un addr = { .sun_family = AF_UNIX };
    snprintf(addr.sun_path, sizeof(addr.sun_path), "/run/estoile-%ld.sock", (long)getpid());
    int server = socket(AF_UNIX, SOCK_STREAM, 0);
    int client = socket(AF_UNIX, SOCK_STREAM, 0);
    REQUIRE(server >= 0 && client >= 0);
    REQUIRE(bind(server, (struct sockaddr *)&addr, sizeof(addr)) == 0);
    REQUIRE(listen(server, 1) == 0);
    REQUIRE(connect(client, (struct sockaddr *)&addr, sizeof(addr)) == 0);
    int peer = accept(server, NULL, NULL);
    REQUIRE(peer >= 0);
    REQUIRE(unlink(addr.sun_path) == 0);
    pthread_t worker;
    void *result = NULL;
    int err = pthread_create(&worker, NULL, write_message, &client);
    if (err) { errno = err; perror("pthread_create"); return 1; }
    REQUIRE(pthread_join(worker, &result) == 0 && !result);
    REQUIRE(recv(peer, buf, 2, MSG_WAITALL) == 2 && !memcmp(buf, "ok", 2));
    close(peer);
    close(client);
    close(server);
    munmap(buf, 4096);
    puts("pthread + shm + Unix socket OK");
    return 0;
}
