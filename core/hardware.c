// What the machine is doing, which Android keeps from apps: /proc/stat, swaps, loadavg and uptime are written here, at the moment a
// program opens them, from what an app may read. The use of each processor comes from the time it spent asleep, which cpuidle counts.
#include "nixbox.h"
struct info { long uptime; unsigned long loads[3], total, freeram, shared, buffer, swap, freeswap; u16 procs, pad; unsigned long high, freehigh; u32 unit; char rest[64]; };

static s64 now(int clock) { struct __kernel_timespec t; SC(__NR_clock_gettime, clock, &t); return t.tv_sec * 1000000 + t.tv_nsec / 1000; }   // in us
static long number(const char *path) {
    char b[24]; long fd = SC(__NR_openat, AT_FDCWD, path, O_RDONLY | O_CLOEXEC); if (fd < 0) return -1;
    long n = SC(__NR_read, fd, b, sizeof b - 1); SC(__NR_close, fd); if (n < 1 || b[0] < '0' || b[0] > '9') return -1;
    b[n] = 0; const char *p = b; return getnum(&p);
}
static s64 asleep(int cpu) {     // in us, -1 when there is no such processor
    s64 sum = -1; char p[80];
    for (int i = 0; i < 10; i++) {
        put(putnum(put(putnum(put(p, "/sys/devices/system/cpu/cpu"), cpu), "/cpuidle/state"), i), "/time");
        long v = number(p); if (v < 0) break; sum = (sum < 0 ? 0 : sum) + v;
    }
    return sum;
}
static char *line(char *e, s64 used, s64 idle) { return put(putnum(put(putnum(put(e, " "), used / 10000), " 0 0 "), idle / 10000), " 0 0 0 0 0 0\n"); }
static int stat(char *b) {
    enum { MAX = 32 }; s64 idle[MAX], used[MAX], all[2] = {0, 0}; int cpus = 0; u64 mine[16], one[16]; char *e = b;
    // The counter of a processor stands still until it wakes, so an idle one would look busy: this thread visits each in turn.
    long set = SC(__NR_sched_getaffinity, 0, sizeof mine, mine);
    for (; cpus < MAX; cpus++) {
        if (set > 0) { memset(one, 0, sizeof one); one[cpus / 64] = 1ul << cpus % 64; SC(__NR_sched_setaffinity, 0, sizeof one, one); }
        s64 i = asleep(cpus), t = now(1 /* MONOTONIC */); if (i < 0) break;
        all[0] += used[cpus] = t > i ? t - i : 0; all[1] += idle[cpus] = i;
    }
    if (set > 0) SC(__NR_sched_setaffinity, 0, set, mine);
    if (!cpus) return 0;
    e = line(put(e, "cpu "), all[0], all[1]);
    for (int i = 0; i < cpus; i++) e = line(putnum(put(e, "cpu"), i), used[i], idle[i]);
    e = putnum(put(e, "intr 0\nctxt 0\nbtime "), (now(0) - now(7 /* BOOTTIME */)) / 1000000);
    return put(e, "\nprocesses 1\nprocs_running 1\nprocs_blocked 0\n") - b;
}
static char *hundredths(char *e, u64 v) { e = put(putnum(e, v / 100), "."); *e++ = '0' + v / 10 % 10; *e++ = '0' + v % 10; *e = 0; return e; }

static int text(const char *f, char *b) {
    char *e = b; struct info s;
    if (streq(f, "stat")) e += stat(b);
    else if (streq(f, "uptime")) {
        s64 idle = 0, i; for (int c = 0; (i = asleep(c)) >= 0; c++) idle += i;
        e = put(hundredths(put(hundredths(e, now(7) / 10000), " "), idle / 10000), "\n");
    } else if (streq(f, "loadavg") || streq(f, "swaps")) {
        if (SC(__NR_sysinfo, &s)) return 0;
        if (*f == 'l') {
            for (int i = 0; i < 3; i++) e = put(hundredths(e, s.loads[i] * 100 >> 16), " ");
            e = put(putnum(put(putnum(put(e, "1/"), s.procs), " "), SC(__NR_getpid)), "\n");
        } else {
            e = put(e, "Filename\t\t\t\tType\t\tSize\t\tUsed\t\tPriority\n"); struct stat st;
            // Android swaps to compressed memory, zram
            int zram = SC(__NR_newfstatat, AT_FDCWD, "/sys/block/zram0", &st, AT_SYMLINK_NOFOLLOW) != -ENOENT;
            if (s.swap) e = put(putnum(put(putnum(put(e, zram ? "/dev/zram0                              partition\t" : "/dev/swap                               partition\t"),
                s.swap * s.unit / 1024), "\t\t"), (s.swap - s.freeswap) * s.unit / 1024), "\t\t-2\n");
        }
    }
    return e - b;
}
// How busy Linux programs kept the GPU since the last look: Mesa counts the time of their work in /dev/shm/nixbox-gpu (busy, its own; then ours)
static int gpu_busy(char *b) {
    struct { u64 busy, last, seen, when, percent; } g; char p[PATHLEN]; put(put(p, S.root), "/dev/shm/nixbox-gpu");
    long fd = SC(__NR_openat, AT_FDCWD, p, O_RDWR | O_CLOEXEC); if (fd < 0) return 0;
    if (SC(__NR_pread64, fd, &g, sizeof g, 0) == sizeof g) {
        u64 t = now(1), d = t - g.when;
        if (d > 200000) { u64 v = g.busy > g.seen ? (g.busy - g.seen) / 10 / d : 0; g.percent = v > 100 ? 100 : v; g.seen = g.busy; g.when = t; SC(__NR_pwrite64, fd, &g.seen, 24, 16); }
    } else g.percent = 0;
    SC(__NR_close, fd); return put(putnum(b, g.percent), " %\n") - b;
}
// A file with the current state for one of these names, or -EACCES
long hardware_open(const char *h, long flags) {
    const char *f = after(h, "/proc/"); int gpu = streq(h, "/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage"); if (!f && !gpu || (flags & O_ACCMODE) != O_RDONLY) return -EACCES;
    char b[4096], name[32]; int n = gpu ? gpu_busy(b) : text(f, b); if (!n) return -EACCES;
    put(put(name, gpu ? "sys-" : "proc-"), gpu ? "gpu" : f); long fd = SC(__NR_memfd_create, name, flags & O_CLOEXEC ? 1 : 0); if (fd < 0) return -EACCES;
    SC(__NR_pwrite64, fd, b, n, 0); return fd;
}
// Programs such as top keep the file open and go back to its start for news
void hardware_rewound(int fd) {
    char l[40], c[64], b[4096]; putnum(put(l, "/proc/self/fd/"), fd);
    long n = SC(__NR_readlinkat, AT_FDCWD, l, c, sizeof c - 1); if (n < 0) return; c[n] = 0;
    const char *f = after(c, "/memfd:proc-"); if (!f) return;
    for (char *p = c; *p; p++) if (*p == ' ') { *p = 0; break; }     // " (deleted)"
    if ((n = text(f, b))) { SC(__NR_pwrite64, fd, b, n, 0); SC(__NR_ftruncate, fd, n); }
}
