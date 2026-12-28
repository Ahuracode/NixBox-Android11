// Control groups, which systemd sorts its programs with, and which Android keeps from apps. /sys/fs/cgroup is a directory of ours with
// the files of cgroup v2, without any controller. Each process carries the number of its group next to its ids (S.id[CG], seen by others in
// /proc/<pid>/environ), so children start in the group of their parent; the number is the inode of the group's directory.
#include "nixbox.h"
#include <asm-generic/statfs.h>
#define EVENTS "populated 0\nfrozen 0\n"
static const char *const files[] = { "cgroup.procs", "cgroup.events", "cgroup.controllers", "cgroup.subtree_control", 0 };
enum { NAME = 224, LIVE = 96 };     // longest name kept for a group, and how many groups with processes are told apart

static const char *rest(const char *h) { const char *r = inside(h, S.real); if (!r) r = inside(h, S.root); return r ? inside(r, CGROUPS) : 0; }
static int full(char *out, int d, const char *h) {      // the whole host path; 0 when there is none
    if (*h == '/') { put(out, h); return 1; }
    int n = fd_path(d, out, PATHLEN - 300); if (n <= 0 || strlen(h) > 256) return 0; if (*h) { out[n] = '/'; put(out + n + 1, h); } return 1;
}
static u32 number(const char *dir) { struct stat st; if (SC(__NR_newfstatat, AT_FDCWD, dir, &st, 0)) return 0; const char *r = rest(dir); return r && !*r ? 0 : st.st_ino % 999999999 + 1; }
static char *link_of(char *b, u32 id) { return putnum(put(put(b, S.root), "/run/nixbox/cgid/"), id); }
static int name_of(u32 id, char *out, int size) {
    char p[200]; long n = 0; if (id) { link_of(p, id); n = SC(__NR_readlinkat, AT_FDCWD, p, out, size - 1); } if (n <= 0) { out[0] = '/'; n = 1; } out[n] = 0; return n;
}
int init_pid(void) {
    static int pid; if (pid) return pid; char p[200], t[16]; put(put(p, S.root), "/run/nixbox/init.pid");
    long fd = SC(__NR_openat, AT_FDCWD, p, O_RDONLY | O_CLOEXEC); if (fd < 0) return 0; long n = SC(__NR_read, fd, t, 15); SC(__NR_close, fd); if (n <= 0) return 0;
    t[n] = 0; const char *s = t; return pid = getnum(&s);
}
// The group of a process, or -1: it is gone or not one of ours
static long group_of(int pid) {
    char p[40], b[80]; char *e = putnum(put(p, "/proc/"), pid);
    for (int i = 0; i < 20; i++) {
        put(e, "/environ"); long fd = SC(__NR_openat, AT_FDCWD, p, O_RDONLY | O_CLOEXEC); if (fd < 0) return -1;
        long n = SC(__NR_pread64, fd, b, 7 + 10 * IDS, 0); SC(__NR_close, fd);
        if (n > 0) { if (n < 7 + 10 * IDS || !after(b, "NIXBOX=")) return -1; b[n - 1] = 0; const char *q = b + 7 + 10 * CG; return getnum(&q); }
        // empty: it has ended, or is on its way from one program to the next
        put(e, "/stat"); fd = SC(__NR_openat, AT_FDCWD, p, O_RDONLY | O_CLOEXEC); if (fd < 0) return -1; n = SC(__NR_read, fd, b, 79); SC(__NR_close, fd); if (n <= 0) return -1; b[n] = 0;
        const char *q = b; while (*q && *q != ')') q++; if (*q && (q[2] == 'Z' || q[2] == 'X')) return -1;
        struct __kernel_timespec t = { 0, 1000000 }; SC(__NR_nanosleep, &t, 0);
    }
    return -1;
}
static int each(int (*f)(void *, int, u32), void *to) {     // all our processes, until f says enough
    long d = SC(__NR_openat, AT_FDCWD, "/proc", O_RDONLY | O_DIRECTORY | O_CLOEXEC); if (d < 0) return 0; char b[4096]; int r = 0;
    for (long n; !r && (n = SC(__NR_getdents64, d, b, sizeof b)) > 0;) for (long o = 0; o < n && !r; o += *(u16 *)(b + o + 16)) {
        const char *s = b + o + 19; if (*s < '0' || *s > '9') continue; int pid = getnum(&s); long g = group_of(pid); if (g >= 0) r = f(to, pid, g);
    }
    SC(__NR_close, d); return r;
}
struct want { u32 id; int fd; };
static int is_in(void *w, int pid, u32 g) { return g == ((struct want *)w)->id; }
static int list(void *w, int pid, u32 g) { struct want *q = w; if (g != q->id) return 0; char t[16]; int n = putnum(t, pid == init_pid() ? 1 : pid) - t; t[n++] = '\n'; SC(__NR_write, q->fd, t, n); return 0; }
static void populated(const char *group, int yes) {      // tells it to those who watch the file, when it is news
    char p[PATHLEN], c; put(put(put(put(p, S.root), CGROUPS), *group == '/' && !group[1] ? "" : group), "/cgroup.events");
    long fd = SC(__NR_openat, AT_FDCWD, p, O_RDWR | O_CLOEXEC); if (fd < 0) return;
    if (SC(__NR_pread64, fd, &c, 1, 10) == 1 && c != '0' + yes) { c = '0' + yes; SC(__NR_pwrite64, fd, &c, 1, 10); } SC(__NR_close, fd);
}
struct live { int n; u32 id[LIVE]; char name[LIVE][NAME]; };
static int gather(void *w, int pid, u32 g) { struct live *l = w; for (int i = 0; i < l->n; i++) if (l->id[i] == g) return 0; if (l->n == LIVE) return 1; l->id[l->n] = g; name_of(g, l->name[l->n++], NAME); return 0; }
static int is_under(void *w, int pid, u32 g) { char n[NAME]; name_of(g, n, NAME); return !!inside(n, w); }
// Looks which groups have run empty. systemd asks for it after its children have ended (rootfs/src/manager.c)
static void refresh(void) {
    struct live l; l.n = 0; if (each(gather, &l)) return;
    char p[200], b[2048]; put(put(p, S.root), "/run/nixbox/cgid"); long d = SC(__NR_openat, AT_FDCWD, p, O_RDONLY | O_DIRECTORY | O_CLOEXEC); if (d < 0) return;
    for (long n; (n = SC(__NR_getdents64, d, b, sizeof b)) > 0;) for (long o = 0; o < n; o += *(u16 *)(b + o + 16)) {
        const char *s = b + o + 19; if (*s < '0' || *s > '9') continue; char g[NAME]; name_of(getnum(&s), g, NAME); int yes = 0;
        for (int i = 0; i < l.n && !yes; i++) yes = !!inside(l.name[i], g);
        if (yes) { populated(g, 1); continue; }
        char e[PATHLEN], c = '0'; put(put(put(put(e, S.root), CGROUPS), g), "/cgroup.events"); long fd = SC(__NR_openat, AT_FDCWD, e, O_RDONLY | O_CLOEXEC); if (fd < 0) continue;
        SC(__NR_pread64, fd, &c, 1, 10); SC(__NR_close, fd);
        if (c == '1' && !each(is_under, g)) populated(g, 0);    // a second look: somebody may have come in since the first
    }
    SC(__NR_close, d);
}
static long enter(const char *dir, int pid) {
    u32 id = number(dir); char g[NAME]; int me = SC(__NR_getpid); if (pid == 1) pid = init_pid();
    if (pid == me) { S.id[CG] = id; write_ids(); }
    else {      // in the memory of the other process, where S is at the same address
        if (group_of(pid) < 0) return -ESRCH; char *at = 0, t[9]; u32 v = id; for (int k = 9; k--;) { t[k] = '0' + v % 10; v /= 10; }
        struct iovec to = { &S.id[CG], 4 }, from = { &id, 4 }, ra = { &S.envids, 8 }, la = { &at, 8 }; long r = SC(__NR_process_vm_writev, pid, &from, 1, &to, 1, 0); if (r < 0) return r;
        if (SC(__NR_process_vm_readv, pid, &la, 1, &ra, 1, 0) == 8 && at) { struct iovec te = { at + 10 * CG, 9 }, lt = { t, 9 }; SC(__NR_process_vm_writev, pid, &lt, 1, &te, 1, 0); }
    }
    for (int n = name_of(id, g, NAME); n > 1;) { populated(g, 1); while (n && g[--n] != '/'); g[n] = 0; }
    return 0;
}
static long text(const char *s, int n) { long fd = SC(__NR_memfd_create, "cgroup", 1 /* CLOEXEC */); if (fd >= 0 && n) { SC(__NR_write, fd, s, n); SC(__NR_lseek, fd, 0, 0); } return fd; }

// Files that are made at the moment they are opened. -ENOTSUP: an ordinary one
long cgroup_open(int d, const char *h, long fl) {
    const char *q; if (fl & O_PATH) return -EOPNOTSUPP;
    if ((q = after(h, "/proc/"))) {
        int pid = 0; if (*q >= '0' && *q <= '9') pid = getnum(&q); else if (!(q = after(q, "self"))) return -EOPNOTSUPP;
        if (streq(q, "/mountinfo") && streq(S.exe, MANAGER)) {      // or it makes a unit of each of Android's two hundred
            char p[200]; put(put(p, S.root), "/usr/lib/nixbox/mountinfo"); return SC(__NR_openat, AT_FDCWD, p, O_RDONLY | O_CLOEXEC); }
        if (!streq(q, "/cgroup") || (fl & O_ACCMODE) != O_RDONLY) return -EOPNOTSUPP;
        char b[NAME + 8]; long g = pid && pid != SC(__NR_getpid) ? group_of(pid) : S.id[CG]; struct stat st;
        if (g < 0) { if (SC(__NR_newfstatat, AT_FDCWD, h, &st, 0)) return -ENOENT; g = 0; }
        char *e = put(b, "0::"); e += name_of(g, e, NAME); *e++ = '\n'; return text(b, e - b);
    }
    const char *base = h; for (q = h; *q; q++) if (*q == '/') base = q + 1;
    if (!(q = after(base, "cgroup.procs"))) return -EOPNOTSUPP;
    char p[PATHLEN]; if (!full(p, d, h) || !rest(p)) return -EOPNOTSUPP;
    char *e = p + strlen(p); while (*e != '/') e--; *e = 0;
    if (*q == ':') {        // cgroup.procs:PID and cgroup.procs:look are orders from systemd
        q++; if (*q == 'l') refresh(); else { long r = enter(p, getnum(&q)); if (r) return r; } return text(0, 0);
    }
    if (*q) return -EOPNOTSUPP;
    if ((fl & O_ACCMODE) == O_RDONLY) {
        struct want w = { number(p), text(0, 0) }; if (w.fd < 0) return w.fd; if (!w.id && *rest(p)) { SC(__NR_close, w.fd); return -ENOENT; }
        each(list, &w); SC(__NR_lseek, w.fd, 0, 0); return w.fd;
    }
    // Who opens it to write means itself. systemd, once it is in a group, moves others, and says whom as above
    struct stat st; if (SC(__NR_newfstatat, AT_FDCWD, p, &st, 0)) return -ENOENT;
    if (!S.id[CG] || !streq(S.exe, MANAGER)) enter(p, SC(__NR_getpid));
    return text(0, 0);
}
void cgroup_made(int d, const char *h) {
    char p[PATHLEN], l[200]; const char *r; if (!full(p, d, h) || !(r = rest(p)) || !*r) return;
    link_of(l, number(p)); SC(__NR_unlinkat, AT_FDCWD, l, 0); SC(__NR_symlinkat, r, AT_FDCWD, l);
    char *e = p + strlen(p); *e++ = '/';
    for (int i = 0; files[i]; i++) { put(e, files[i]); long fd = SC(__NR_openat, AT_FDCWD, p, O_WRONLY | O_CREAT | O_CLOEXEC, 0644); if (fd < 0) continue; if (i == 1) SC(__NR_write, fd, EVENTS, sizeof EVENTS - 1); SC(__NR_close, fd); }
}
long cgroup_remove(int d, const char *h) {
    char p[PATHLEN], l[200], b[1024]; const char *r; if (!full(p, d, h) || !(r = rest(p)) || !*r) return -EOPNOTSUPP;
    long fd = SC(__NR_openat, AT_FDCWD, p, O_RDONLY | O_DIRECTORY | O_CLOEXEC); if (fd < 0) return fd; int inner = 0;
    for (long n; (n = SC(__NR_getdents64, fd, b, sizeof b)) > 0;) for (long o = 0; o < n; o += *(u16 *)(b + o + 16)) if (b[o + 18] == 4 && b[o + 19] != '.') inner = 1;
    SC(__NR_close, fd); struct want w = { number(p) }; if (inner || each(is_in, &w)) return -EBUSY;
    link_of(l, w.id); char *e = p + strlen(p); *e = '/'; for (int i = 0; files[i]; i++) { put(e + 1, files[i]); SC(__NR_unlinkat, AT_FDCWD, p, 0); } *e = 0;
    long q = SC(__NR_unlinkat, AT_FDCWD, p, AT_REMOVEDIR); if (!q) SC(__NR_unlinkat, AT_FDCWD, l, 0); return q;
}
void cgroup_statfs(int fd, const char *h, void *to) { char p[PATHLEN]; if (h ? !!rest(h) : fd_path(fd, p, PATHLEN) > 0 && rest(p)) ((struct statfs *)to)->f_type = 0x63677270; }
