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

// ---- System V semaphores and message queues ----
// Android's filter forbids them (semget, semop, msgget ... answer ENOSYS without NixBox). Each set or queue is a small file in /dev/shm that every
// process maps shared: a lock, a counter that changes with every change, and the values. A lock word holds the pid of its owner, so that a
// lock left by a killed process is taken over. A call that has to wait does not wait here, inside the signal handler with all signals blocked:
// it waits on the counter after the handler, with the program's own signal mask (so ^C ends it), and then runs again from the start.
// Plain FUTEX_WAIT/FUTEX_WAKE on shared memory, ARMv8.0 exclusive loads/stores: all a 4.14 kernel and a Cortex-A55 have. SEM_UNDO is accepted
// and not done (a process that dies does not give its semaphores back).
#include <linux/sem.h>
#include <linux/msg.h>
struct ipcfile { u32 lock, seq, removed, kind; u32 n; u32 pad; s64 otime, ctime; u32 lspid, lrpid; s64 rtime; u32 bytes, count; u32 qbytes, pad2; };
struct semval { int val, pid; };
#define QDATA 32768                 // room for the records of a queue: text bytes are limited to qbytes (16384, MSGMNB) as on Linux
#define MSGMAX_ 8192
struct qrec { s64 type; u32 len, pad; };
static long fx(u32 *w, int op, u32 v, const void *t) { return SC(__NR_futex, w, op, v, t, 0, 0); }
static s64 seconds(void) { struct __kernel_timespec t; SC(__NR_clock_gettime, 0, &t); return t.tv_sec; }
static void lk(u32 *l) {
    u32 me = SC(__NR_getpid);
    for (;;) {
        u32 z = 0; if (__atomic_compare_exchange_n(l, &z, me, 0, __ATOMIC_ACQUIRE, __ATOMIC_RELAXED)) return;
        if (z == me) return;                                    // a thread of ours, or a pid used again: ours
        struct __kernel_timespec t = { 0, 20000000 }; fx(l, FUTEX_WAIT, z, &t);
        if (SC(__NR_kill, z, 0) == -ESRCH) __atomic_compare_exchange_n(l, &z, me, 0, __ATOMIC_ACQUIRE, __ATOMIC_RELAXED);   // its owner died
    }
}
static void unlk(u32 *l) { __atomic_store_n(l, 0, __ATOMIC_RELEASE); fx(l, FUTEX_WAKE, 0x7fffffff, 0); }
static void changed(struct ipcfile *h) { __atomic_add_fetch(&h->seq, 1, __ATOMIC_RELEASE); fx(&h->seq, FUTEX_WAKE, 0x7fffffff, 0); }
// mappings stay: a waiter sleeps on a word in one of them
#define OPEN 64
static struct { int id; u64 size; struct ipcfile *h; } open_[OPEN];
static struct ipcfile *ipc_map(int kind, int id) {
    for (int i = 0; i < OPEN; i++) if (open_[i].h && open_[i].id == id && (int)open_[i].h->kind == kind) {
        struct stat st; char p[300]; char k[2] = { (char)kind, 0 }; name(p, k, id);
        if (open_[i].h->removed) return open_[i].h;            // the caller says EIDRM (a waiter that wakes) or EINVAL
        if (!SC(__NR_newfstatat, AT_FDCWD, p, &st, 0)) return open_[i].h;
        SC(__NR_munmap, open_[i].h, open_[i].size); open_[i].h = 0; return 0;
    }
    char p[300]; char k[2] = { (char)kind, 0 }; name(p, k, id); long fd = SC(__NR_openat, AT_FDCWD, p, O_RDWR | O_CLOEXEC); if (fd < 0) return 0;
    struct stat st; long r = SC(__NR_fstat, fd, &st); if (r || st.st_size < (long)sizeof(struct ipcfile)) { SC(__NR_close, fd); return 0; }
    r = SC(__NR_mmap, 0, st.st_size, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0); SC(__NR_close, fd); if (r < 0 && r > -4096) return 0;
    struct ipcfile *h = (void *)r; if ((int)h->kind != kind || h->removed) { SC(__NR_munmap, r, st.st_size); return 0; }
    int slot = -1; for (int i = 0; i < OPEN; i++) if (!open_[i].h) { slot = i; break; }
    if (slot < 0) { slot = (u32)id % OPEN; SC(__NR_munmap, open_[slot].h, open_[slot].size); }   // full: one is mapped again when needed
    open_[slot].id = id; open_[slot].size = st.st_size; open_[slot].h = h; return h;
}
// semget and msgget: the id of KEY (made when asked to), as shmget does it
static long ipc_get(int kind, u32 key, int flags, u64 size, u32 n) {
    char p[300], q[300], t[24], kk[3] = { 'k', (char)kind, 0 }, k[2] = { (char)kind, 0 };
    if (key) {
        name(q, kk, key); long r = SC(__NR_openat, AT_FDCWD, q, O_RDONLY | O_CLOEXEC);
        if (r >= 0) { long m = SC(__NR_read, r, t, 20); SC(__NR_close, r); if (m > 0) { t[m] = 0; const char *z = t; long id = getnum(&z); struct ipcfile *h = ipc_map(kind, id);
            if (h && !h->removed) { if ((flags & IPC_CREAT) && (flags & IPC_EXCL)) return -EEXIST; if (kind == 'S' && n > h->n) return -EINVAL; return id; } } }
        if (!(flags & IPC_CREAT)) return -ENOENT;
    }
    long id = new_id(); name(p, k, id); long fd = SC(__NR_openat, AT_FDCWD, p, O_RDWR | O_CREAT | O_EXCL | O_CLOEXEC, 0600); if (fd < 0) return fd == -EEXIST ? -ENOSPC : fd;
    long r = SC(__NR_ftruncate, fd, (size + 4095) & ~4095ul);
    struct ipcfile h; memset(&h, 0, sizeof h); h.kind = kind; h.n = n; h.ctime = seconds(); h.qbytes = 16384;
    if (!r) r = SC(__NR_pwrite64, fd, &h, sizeof h, 0) == sizeof h ? 0 : -EIO;
    SC(__NR_close, fd); if (r) { SC(__NR_unlinkat, AT_FDCWD, p, 0); return r; }
    if (key) { fd = SC(__NR_openat, AT_FDCWD, q, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0600); if (fd >= 0) { SC(__NR_write, fd, t, putnum(t, id) - t); SC(__NR_close, fd); } }
    return id;
}
static long ipc_rm(int kind, int id) {
    struct ipcfile *h = ipc_map(kind, id); if (!h || h->removed) return -EINVAL;
    char p[300]; char k[2] = { (char)kind, 0 }; name(p, k, id);
    lk(&h->lock); h->removed = 1; changed(h); unlk(&h->lock); SC(__NR_unlinkat, AT_FDCWD, p, 0); return 0;
}
static void perm(struct ipc64_perm *pm, u32 key) { pm->key = key; pm->uid = pm->cuid = S.id[EUID]; pm->gid = pm->cgid = S.id[EGID]; pm->mode = 0600; }
// The call has to wait: until the counter moves from seen, with the program's signal mask; then it runs again (restart).
static long wait_then_again(struct later *l, struct ipcfile *h, u32 seen, long timeout) { return wait_again(l, &h->seq, seen, timeout); }
long sem_call(int nr, const long *a, struct later *l) {
    switch (nr) {
    case __NR_semget: { int n = a[1]; if (n < 0 || n > 32000 || (!n && (a[2] & IPC_CREAT) && !a[0])) return -EINVAL;
        return ipc_get('S', a[0], a[2], sizeof(struct ipcfile) + (u64)(n ? n : 0) * sizeof(struct semval), n); }
    case __NR_semop: case __NR_semtimedop: {
        struct ipcfile *h = ipc_map('S', a[0]); if (!h) return -EINVAL;
        const struct sembuf *ops = (void *)a[1]; long n = a[2]; if (n < 1 || n > 500) return n < 1 ? -EINVAL : -E2BIG;
        struct semval *v = (void *)(h + 1); int wait = 0, nowait = 0;
        lk(&h->lock); if (h->removed) { unlk(&h->lock); return -EIDRM; }
        u32 seen = h->seq;
        for (long i = 0; i < n; i++) { if (ops[i].sem_num >= h->n) { unlk(&h->lock); return -EFBIG; } }
        // all or nothing: try on a copy of the values the operations touch
        int val[500]; for (long i = 0; i < n; i++) val[i] = v[ops[i].sem_num].val;
        for (long i = 0; i < n && !wait; i++) {
            int now = val[i]; for (long j = 0; j < i; j++) if (ops[j].sem_num == ops[i].sem_num) now = val[j];
            int op = ops[i].sem_op;
            if (op < 0 && now + op < 0) wait = 1; else if (op == 0 && now) wait = 1;
            else if (op > 0 && now > 32767 - op) { unlk(&h->lock); return -ERANGE; }
            else { val[i] = now + op; for (long j = 0; j < i; j++) if (ops[j].sem_num == ops[i].sem_num) val[j] = val[i]; }
            if (wait) nowait = ops[i].sem_flg & IPC_NOWAIT;
        }
        if (wait) { unlk(&h->lock); return nowait ? -EAGAIN : wait_then_again(l, h, seen, nr == __NR_semtimedop ? a[3] : 0); }
        int pid = SC(__NR_getpid); for (long i = 0; i < n; i++) { v[ops[i].sem_num].val = val[i]; v[ops[i].sem_num].pid = pid; }
        h->otime = seconds(); changed(h); unlk(&h->lock); return 0;
    }
    case __NR_semctl: {
        int cmd = a[2] & 0xff; long arg = a[3];
        if (cmd == IPC_INFO || cmd == SEM_INFO) { struct seminfo *s = (void *)arg; memset(s, 0, sizeof *s); s->semmni = 32000; s->semmsl = 32000; s->semmns = 1024000000; s->semopm = 500; s->semvmx = 32767; s->semmap = s->semmns; s->semmnu = s->semmns; s->semume = 500; return 0; }
        struct ipcfile *h = ipc_map('S', a[0]); if (!h || h->removed) return -EINVAL;
        if (cmd == IPC_RMID) return ipc_rm('S', a[0]);
        struct semval *v = (void *)(h + 1); long r = 0; int k = a[1];
        if ((cmd == GETVAL || cmd == SETVAL || cmd == GETPID || cmd == GETNCNT || cmd == GETZCNT) && (k < 0 || (u32)k >= h->n)) return -EINVAL;
        lk(&h->lock);
        switch (cmd) {
        case IPC_STAT: case SEM_STAT: { struct semid64_ds *s = (void *)arg; memset(s, 0, sizeof *s); perm(&s->sem_perm, 0); s->sem_nsems = h->n; s->sem_otime = h->otime; s->sem_ctime = h->ctime; r = cmd == SEM_STAT ? a[0] : 0; break; }
        case IPC_SET: break;
        case GETVAL: r = v[k].val; break;
        case GETPID: r = v[k].pid; break;
        case GETNCNT: case GETZCNT: r = 0; break;     // not counted
        case SETVAL: if ((int)arg < 0 || (int)arg > 32767) { r = -ERANGE; break; } v[k].val = arg; h->ctime = seconds(); changed(h); break;
        case GETALL: { unsigned short *o = (void *)arg; for (u32 i = 0; i < h->n; i++) o[i] = v[i].val; break; }
        case SETALL: { const unsigned short *in = (void *)arg; for (u32 i = 0; i < h->n; i++) if (in[i] > 32767) { r = -ERANGE; break; }
            if (!r) { for (u32 i = 0; i < h->n; i++) v[i].val = in[i]; h->ctime = seconds(); changed(h); } break; }
        default: r = -EINVAL;
        }
        unlk(&h->lock); return r;
    }
    case __NR_msgget: return ipc_get('Q', a[0], a[1], sizeof(struct ipcfile) + QDATA, 0);
    case __NR_msgsnd: {
        struct ipcfile *h = ipc_map('Q', a[0]); if (!h) return -EINVAL;
        const struct { long type; char text[]; } *m = (void *)a[1]; u64 len = a[2];
        if (len > MSGMAX_) return -EINVAL; if (m->type < 1) return -EINVAL;
        u64 rec = (sizeof(struct qrec) + len + 7) & ~7ul; char *d = (char *)(h + 1);
        lk(&h->lock); if (h->removed) { unlk(&h->lock); return -EIDRM; }
        u32 used = 0; for (u32 i = 0, o = 0; i < h->count; i++) { struct qrec *q = (void *)(d + o); o += (sizeof *q + q->len + 7) & ~7u; used = o; }
        if (h->bytes + len > h->qbytes || used + rec > QDATA) { u32 seen = h->seq; unlk(&h->lock); return a[3] & IPC_NOWAIT ? -EAGAIN : wait_then_again(l, h, seen, 0); }
        struct qrec *q = (void *)(d + used); q->type = m->type; q->len = len; q->pad = 0; memcpy(q + 1, m->text, len);
        h->count++; h->bytes += len; h->lspid = SC(__NR_getpid); h->otime = seconds(); changed(h); unlk(&h->lock); return 0;
    }
    case __NR_msgrcv: {
        struct ipcfile *h = ipc_map('Q', a[0]); if (!h) return -EINVAL;
        struct { long type; char text[]; } *m = (void *)a[1]; long size = a[2], want = a[3]; int fl = a[4];
        if (size < 0) return -EINVAL; if (fl & 040000 /* MSG_COPY */) return -ENOSYS;
        char *d = (char *)(h + 1);
        lk(&h->lock); if (h->removed) { unlk(&h->lock); return -EIDRM; }
        u32 at = 0, o = 0; int found = 0; s64 best = 0;
        for (u32 i = 0; i < h->count; i++) {
            struct qrec *q = (void *)(d + o); u32 next = o + ((sizeof *q + q->len + 7) & ~7u);
            int fits = want == 0 || (want > 0 && ((fl & MSG_EXCEPT) ? q->type != want : q->type == want)) || (want < 0 && q->type <= -want);
            if (fits && (!found || (want < 0 && q->type < best))) { found = 1; at = o; best = q->type; if (want >= 0) break; }
            o = next;
        }
        if (!found) { u32 seen = h->seq; unlk(&h->lock); return fl & IPC_NOWAIT ? -ENOMSG : wait_then_again(l, h, seen, 0); }
        struct qrec *q = (void *)(d + at); u32 len = q->len, rec = (sizeof *q + len + 7) & ~7u;
        if (len > size && !(fl & MSG_NOERROR)) { unlk(&h->lock); return -E2BIG; }
        u32 n = len < size ? len : size; m->type = q->type; memcpy(m->text, q + 1, n);
        u32 end = 0; for (u32 i = 0, p = 0; i < h->count; i++) { struct qrec *x = (void *)(d + p); p += (sizeof *x + x->len + 7) & ~7u; end = p; }
        memmove(d + at, d + at + rec, end - at - rec); h->count--; h->bytes -= len; h->lrpid = SC(__NR_getpid); h->rtime = seconds(); changed(h); unlk(&h->lock); return n;
    }
    case __NR_msgctl: {
        int cmd = a[1] & 0xff;
        if (cmd == IPC_INFO || cmd == MSG_INFO) { struct msginfo *s = (void *)a[2]; memset(s, 0, sizeof *s); s->msgmax = MSGMAX_; s->msgmnb = 16384; s->msgmni = 32000; s->msgssz = 16; s->msgtql = 32000; s->msgpool = 32000; s->msgmap = 32000; s->msgseg = 0xffff; return 0; }
        struct ipcfile *h = ipc_map('Q', a[0]); if (!h || h->removed) return -EINVAL;
        if (cmd == IPC_RMID) return ipc_rm('Q', a[0]);
        if (cmd == IPC_STAT || cmd == MSG_STAT) { struct msqid64_ds *s = (void *)a[2]; memset(s, 0, sizeof *s); lk(&h->lock); perm(&s->msg_perm, 0);
            s->msg_cbytes = h->bytes; s->msg_qnum = h->count; s->msg_qbytes = h->qbytes; s->msg_lspid = h->lspid; s->msg_lrpid = h->lrpid; s->msg_stime = h->otime; s->msg_rtime = h->rtime; s->msg_ctime = h->ctime; unlk(&h->lock); return cmd == MSG_STAT ? a[0] : 0; }
        if (cmd == IPC_SET) { const struct msqid64_ds *s = (void *)a[2]; lk(&h->lock); if (s->msg_qbytes && s->msg_qbytes <= 16384) h->qbytes = s->msg_qbytes; h->ctime = seconds(); unlk(&h->lock); return 0; }
        return -EINVAL;
    }
    }
    return -ENOSYS;
}
