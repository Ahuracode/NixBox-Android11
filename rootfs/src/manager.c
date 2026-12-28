// Loaded into the programs of systemd by core/trap.c. Our init is an ordinary process with an ordinary number, but systemd only runs a system as process 1:
// here it is told that it is. And it learns from a system call what the kernel would tell it by itself about groups that run empty.
#include <stddef.h>
#define AT(p) __attribute__((visibility(p)))
extern char **environ; int *__errno_location(void);
static long sys(long n, long a, long b, long c, long d, long e, long f) {
    register long x8 asm("x8") = n, x0 asm("x0") = a, x1 asm("x1") = b, x2 asm("x2") = c, x3 asm("x3") = d, x4 asm("x4") = e, x5 asm("x5") = f;
    asm volatile("svc #0" : "+r"(x0) : "r"(x8), "r"(x1), "r"(x2), "r"(x3), "r"(x4), "r"(x5) : "memory", "cc"); return x0;
}
static long ret(long r) { if (r < 0 && r > -4096) { *__errno_location() = -r; return -1; } return r; }
static long open_(const char *p, int fl) { return sys(56, -100, (long)p, fl | 02000000, 0, 0, 0); }
static long me(void) { return sys(172, 0, 0, 0, 0, 0, 0); }
static int init;    // its real number, in the init only

__attribute__((constructor)) static void begin(void) {
    char t[16]; long fd = open_("/run/nixbox/init.pid", 0), n = fd < 0 ? 0 : sys(63, fd, (long)t, 15, 0, 0, 0); int pid = 0; if (fd >= 0) sys(57, fd, 0, 0, 0, 0, 0);
    for (int i = 0; i < n && t[i] >= '0' && t[i] <= '9'; i++) pid = pid * 10 + t[i] - '0'; if (pid == me()) init = pid;
    char **o = environ; for (char **e = environ; *e; e++) { const char *a = *e, *b = "LD_PRELOAD="; while (*b && *a == *b) a++, b++; if (*b) *o++ = *e; } *o = 0;   // not for its children
}
AT("default") int getpid(void) { int p = me(); return p == init ? 1 : p; }      // a child it forks is not the init
AT("default") long syscall(long n, long a, long b, long c, long d, long e, long f) { return ret(sys(n, n == 434 /* pidfd_open */ && a == 1 && init ? init : a, b, c, d, e, f)); }
AT("default") int waitid(int type, unsigned id, void *si, int options) {
    long r = sys(95, type, id, (long)si, options, 0, 0);
    // all the ended ones are dealt with
    if (type == 0 && (r < 0 || !((int *)si)[4])) { long fd = open_("/sys/fs/cgroup/cgroup.procs:look", 0); if (fd >= 0) sys(57, fd, 0, 0, 0, 0, 0); }
    return ret(r);
}
AT("default") int cg_attach(const char *group, int pid) {
    char p[4096], *o = p; for (const char *s = "/sys/fs/cgroup"; *s;) *o++ = *s++; for (const char *s = group; *s && o < p + 4000;) *o++ = *s++;
    for (const char *s = "/cgroup.procs:"; *s;) *o++ = *s++; char b[12]; int n = 0; if (!pid) pid = me(); do b[n++] = '0' + pid % 10; while (pid /= 10); while (n) *o++ = b[--n]; *o = 0;
    long fd = open_(p, 1); if (fd < 0) return fd; sys(57, fd, 0, 0, 0, 0, 0); return 0;
}
// 1: a child of ours, so that we will hear when it ends. The original compares with getpid()
AT("default") int pidref_is_my_child(const int *ref) {
    char p[32] = "/proc/", t[256]; int n = 0, k = 6, pid = ref[0]; char b[12]; if (pid <= 1) return 0; do b[n++] = '0' + pid % 10; while (pid /= 10); while (n) p[k++] = b[--n];
    for (const char *s = "/stat"; *s;) p[k++] = *s++; p[k] = 0; long fd = open_(p, 0); if (fd < 0) return fd == -2 ? -3 : fd; long r = sys(63, fd, (long)t, 255, 0, 0, 0); sys(57, fd, 0, 0, 0, 0, 0); if (r <= 0) return -3;
    while (r && t[r - 1] != ')') r--; t[255] = 0; int up = 0; for (char *s = t + r + 3; *s >= '0' && *s <= '9'; s++) up = up * 10 + *s - '0'; return up == me();
}
// Files of /proc that can be watched for changes are ordinary ones here, which never change
AT("default") int epoll_ctl(int ep, int op, int fd, void *ev) { long r = sys(21, ep, op, fd, (long)ev, 0, 0); return r == -1 /* EPERM */ && op != 2 ? 0 : ret(r == -2 && op == 2 ? 0 : r); }
// The root file system is complete as it is, and Android lets nobody change it
AT("default") int mount(const char *a, const char *b, const char *c, unsigned long d, const void *e) { if (init && me() == init) return 0; *__errno_location() = 1; return -1; }
AT("default") int umount2(const char *a, int b) { if (init && me() == init) return 0; *__errno_location() = 1; return -1; }
