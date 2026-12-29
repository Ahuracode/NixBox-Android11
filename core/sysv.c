// System V shared memory, which Android's kernel does not have: files in /dev/shm.
#include "nixbox.h"
#include <linux/shm.h>
#define MAPS 512
static struct { u64 at, size; int id; } maps[MAPS];
// A segment that is deleted while only its maker has it lives on until somebody else takes it: X clients delete theirs at once, before X
// comes to attach it. The mode of the file says so: OTHERS once another process has it, DOOMED once it is deleted.
enum { OTHERS = 0010, DOOMED = 0100, MADE = 64 }; static int made[MADE], made_n;
static int is_mine(int id) { for (int i = 0; i < MADE; i++) if (made[i] == id) return 1; return 0; }
static char *name(char *b, const char *kind, u64 id) { return putnum(put(put(put(b, S.root), "/dev/shm/.sysv-"), kind), id); }
static long new_id(void) { u32 v = 0; if (SC(__NR_getrandom, &v, 4, 0) != 4) { struct __kernel_timespec t; SC(__NR_clock_gettime, 1, &t); v = t.tv_nsec ^ t.tv_sec << 20 ^ SC(__NR_getpid) << 8; } return v & 0x3fffffff; }
long sysv(int nr, const long *a) {
    char p[300], q[300]; long fd, r; struct stat st;
    switch (nr) {
    case __NR_shmget: {
        u32 key = a[0]; char t[24];
        if (key) {      // the file of a key contains the id
            name(q, "k", key); r = SC(__NR_openat, AT_FDCWD, q, O_RDONLY | O_CLOEXEC);
            if (r >= 0) { long n = SC(__NR_read, r, t, 20); SC(__NR_close, r); if (n > 0) { t[n] = 0; const char *z = t; long id = getnum(&z); name(p, "", id);
                if (!SC(__NR_newfstatat, AT_FDCWD, p, &st, 0)) { if ((a[2] & IPC_CREAT) && (a[2] & IPC_EXCL)) return -EEXIST; return a[1] > st.st_size ? -EINVAL : id; } } }
            if (!(a[2] & IPC_CREAT)) return -ENOENT;
        }
        if (a[1] <= 0) return -EINVAL;
        long id = new_id(); name(p, "", id); fd = SC(__NR_openat, AT_FDCWD, p, O_RDWR | O_CREAT | O_EXCL | O_CLOEXEC, 0600); if (fd < 0) return fd;
        r = SC(__NR_ftruncate, fd, (a[1] + 4095) & ~4095l); SC(__NR_close, fd); if (r) return r;
        if (key) { fd = SC(__NR_openat, AT_FDCWD, q, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0600); if (fd >= 0) { SC(__NR_write, fd, t, putnum(t, id) - t); SC(__NR_close, fd); } }
        made[__atomic_fetch_add(&made_n, 1, __ATOMIC_RELAXED) % MADE] = id; return id;
    }
    case __NR_shmat: {
        int ro = a[2] & SHM_RDONLY; name(p, "", a[0]); fd = SC(__NR_openat, AT_FDCWD, p, (ro ? O_RDONLY : O_RDWR) | O_CLOEXEC); if (fd < 0) return -EINVAL;
        if (SC(__NR_fstat, fd, &st) || !st.st_size) { SC(__NR_close, fd); return -EINVAL; } r = SC(__NR_mmap, a[1], st.st_size, ro ? PROT_READ : PROT_READ | PROT_WRITE, MAP_SHARED | (a[1] ? MAP_FIXED : 0), fd, 0); SC(__NR_close, fd);
        if (r < 0 && r > -4096) return r;
        if (!is_mine(a[0])) { if (st.st_mode & DOOMED) SC(__NR_unlinkat, AT_FDCWD, p, 0); else if (!(st.st_mode & OTHERS)) SC(__NR_fchmodat, AT_FDCWD, p, 0600 | OTHERS); }
        // an attachment shmdt cannot find again would stay mapped for good: with the table full, refuse it as the kernel does (SHMSEG)
        for (int i = 0; i < MAPS; i++) { u64 z = 0; if (__atomic_compare_exchange_n(&maps[i].at, &z, r, 0, __ATOMIC_ACQ_REL, __ATOMIC_RELAXED)) { maps[i].size = st.st_size; maps[i].id = a[0]; return r; } }
        if (!a[1]) SC(__NR_munmap, r, st.st_size); return -EMFILE;
    }
    case __NR_shmdt:
        for (int i = 0; i < MAPS; i++) if (maps[i].at == a[0] && a[0]) {
            u64 n = maps[i].size; name(p, "", maps[i].id); if (!SC(__NR_newfstatat, AT_FDCWD, p, &st, 0) && st.st_mode & DOOMED) SC(__NR_unlinkat, AT_FDCWD, p, 0);
            maps[i].at = 0; return SC(__NR_munmap, a[0], n); }
        return -EINVAL;
    case __NR_shmctl: {
        int cmd = a[1] & 0xff; name(p, "", a[0]);
        if (cmd == IPC_RMID && is_mine(a[0]) && !SC(__NR_newfstatat, AT_FDCWD, p, &st, 0) && !(st.st_mode & (OTHERS | DOOMED)))
            for (int i = 0; i < MAPS; i++) if (maps[i].at && maps[i].id == a[0]) return SC(__NR_fchmodat, AT_FDCWD, p, 0600 | DOOMED);
        if (cmd == IPC_RMID) return SC(__NR_unlinkat, AT_FDCWD, p, 0) ? -EINVAL : 0;
        if (cmd == IPC_STAT || cmd == SHM_STAT) {
            if (SC(__NR_newfstatat, AT_FDCWD, p, &st, 0)) return -EINVAL; struct shmid64_ds *s = (void *)a[2]; memset(s, 0, sizeof *s);
            s->shm_segsz = st.st_size; s->shm_perm.mode = 0600; s->shm_perm.uid = s->shm_perm.cuid = S.id[EUID]; s->shm_nattch = 1; return 0;
        }
        return cmd == IPC_SET ? 0 : -EINVAL;
    }
    }
    return -ENOSYS;
}
