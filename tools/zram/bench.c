#define _GNU_SOURCE
#include <errno.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/swap.h>
#include <sys/syscall.h>
#include <sys/uio.h>
#include <sys/wait.h>
#include <time.h>
#include <unistd.h>
#define CHECK(x)                                                                                   \
    do {                                                                                           \
        if (!(x)) {                                                                                \
            perror(#x);                                                                            \
            exit(1);                                                                               \
        }                                                                                          \
    } while (0)
#ifdef LEGACY
#include <fcntl.h>
#include <stdint.h>
static void put(char *path, char *s) {
    int fd = open(path, O_WRONLY);
    CHECK(fd >= 0 && write(fd, s, strlen(s)) == (ssize_t)strlen(s));
    close(fd);
}
static void touch(int pid, void *p, size_t len) {
    char path[64], buf[64 * 4096];
    uint64_t entries[4096];
    snprintf(path, sizeof(path), "/proc/%d/mem", pid);
    int mem = open(path, O_RDONLY);
    snprintf(path, sizeof(path), "/proc/%d/pagemap", pid);
    int map = open(path, O_RDONLY);
    CHECK(mem >= 0 && map >= 0);
    for (size_t page = (uintptr_t)p / 4096, left = len / 4096; left;) {
        size_t n = left > 4096 ? 4096 : left;
        CHECK(pread(map, entries, n * 8, page * 8) == (ssize_t)n * 8);
        for (size_t i = 0; i < n;) {
            size_t j = i;
            while (j < n && j - i < 64 && (entries[j] & (1ULL << 62)))
                j++;
            if (j > i)
                CHECK(pread(mem, buf, (j - i) * 4096, (page + i) * 4096) ==
                      (ssize_t)(j - i) * 4096);
            i = j > i ? j : i + 1;
        }
        left -= n;
        page += n;
    }
    close(mem);
    close(map);
}
#define EVICT() ((void)0)
#else
#define EVICT() CHECK(!madvise(p, len, MADV_PAGEOUT))
#endif
#define MB (1024UL * 1024)
static double now(void) {
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return t.tv_sec * 1000.0 + t.tv_nsec / 1e6;
}
static long value(char *path, char *key) {
    FILE *f = fopen(path, "r");
    CHECK(f);
    char line[256];
    long n = -1;
    while (fgets(line, sizeof(line), f))
        if (strstr(line, key)) {
            if (strstr(path, "swaps"))
                sscanf(line, "%*s%*s%*s%ld", &n);
            else
                sscanf(line, "%*s%ld", &n);
        }
    fclose(f);
    CHECK(n >= 0);
    return n;
}
// Кожне слово залежить від позиції та номера процесу.
static unsigned pattern(size_t i, int id) { return (i / 1024) * 7919u + i % 8 + id * 1000003u; }
static void run(char *name, int mb, int count, int shared, int advise) {
    int ready[2], go[2], pids[32];
    CHECK(!pipe(ready) && !pipe(go));
    size_t len = mb * MB / (shared ? 1 : count);
    unsigned *p = mmap(NULL, len, PROT_READ | PROT_WRITE, MAP_ANONYMOUS | MAP_PRIVATE, -1, 0);
    CHECK(p != MAP_FAILED);
    if (shared) {
        for (size_t i = 0; i < len / 4; i++)
            p[i] = pattern(i, 0);
        EVICT();
    }
    char c = 0;
    for (int j = 0; j < count; j++) {
        pids[j] = fork();
        CHECK(pids[j] >= 0);
        if (!pids[j]) {
            if (!shared) {
                for (size_t i = 0; i < len / 4; i++)
                    p[i] = pattern(i, j);
                EVICT();
            }
            CHECK(write(ready[1], &c, 1) == 1 && read(go[0], &c, 1) == 1);
            for (size_t i = 0; i < len / 4; i++)
                if (p[i] != pattern(i, shared ? 0 : j))
                    _exit(2);
            _exit(0);
        }
    }
    for (int j = 0; j < count; j++)
        CHECK(read(ready[0], &c, 1) == 1);
#ifdef LEGACY
    put("/cg/bench/memory.limit_in_bytes", "4M");
    put("/cg/bench/memory.limit_in_bytes", "-1");
#endif
    long used = value("/proc/swaps", "zram0"), avail = value("/proc/meminfo", "MemAvailable:");
    CHECK(used > 0);
    double start = now();
#ifdef LEGACY
    if (advise)
        for (int j = 0; j < count; j++)
            touch(pids[j], p, len);
#else
    if (advise)
        for (int j = 0; j < count; j++) {
            int fd = syscall(SYS_pidfd_open, pids[j], 0);
            struct iovec v = {p, len};
            CHECK(fd >= 0);
            long advised = syscall(SYS_process_madvise, fd, &v, 1, MADV_WILLNEED, 0);
            // На 5.10 виклик уже існує, проте для іншого процесу ця порада ще недоступна.
            if (j == 0 && advised < 0 && errno == EINVAL) {
                close(fd);
                advise = 2;
                break;
            }
            CHECK(advised == (long)len);
            close(fd);
        }
#endif
    CHECK(!swapoff("/dev/zram0"));
    double elapsed = now() - start;
    CHECK(!swapon("/dev/zram0", 0));
    for (int j = 0; j < count; j++)
        CHECK(write(go[1], &c, 1) == 1);
    for (int j = 0; j < count; j++) {
        int status;
        CHECK(waitpid(pids[j], &status, 0) > 0 && status == 0);
    }
    munmap(p, len);
    for (int i = 0; i < 2; i++) {
        close(go[i]);
        close(ready[i]);
    }
    printf("PASS %s %d %ld %ld %.2f\n", name, advise, used, avail, elapsed);
}
int main(void) {
    setbuf(stdout, NULL);
    // Запобіжник від випадкового запуску поза тестовим initramfs.
    if (getppid() != 1 || getpagesize() != 4096 || access("/bench", X_OK) != 0)
        return 2;
    for (int i = 0; i < 3; i++)
        for (int a = 0; a < 2; a++) {
            int mode = a ^ (i % 2);
#ifdef LEGACY
            run("small", 6, 1, 0, mode);
            run("large", 32, 1, 0, mode);
            run("many", 32, 16, 0, mode);
            run("fork", 16, 4, 1, mode);
            run("tight", 64, 1, 0, mode);
#else
            run("small", 2, 1, 0, mode);
            run("large", 64, 1, 0, mode);
            run("many", 64, 32, 0, mode);
            run("fork", 32, 4, 1, mode);
            run("tight", 112, 1, 0, mode);
#endif
        }
}
