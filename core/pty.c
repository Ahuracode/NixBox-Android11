// libnbpty.so ROWS COLS PROGRAM [ARG...]
// Runs PROGRAM (in NixBox: libnixbox.so with its arguments) as the leader of a new session on a new pseudo terminal, and relays
// between that terminal and this program's stdin/stdout, which are pipes to the app's terminal view. Java cannot open a pseudo
// terminal without JNI; this small static program does it instead, so the app needs no JNI library and no copy of the phone's libraries.
// Input is passed on unchanged, except a frame 0xff R1 R0 C1 C0 (rows and columns, big-endian), which sets the terminal's size: UTF-8
// never contains the byte 0xff. The exit code is the program's, or 128 + the signal that ended it.
#include "sys.h"
#include <asm-generic/ioctls.h>
#include <asm-generic/termbits.h>
#include <asm-generic/termios.h>
#include <linux/sched.h>
#include <linux/wait.h>
#include <linux/poll.h>
#include <linux/signal.h>

void *memcpy(void *d, const void *s, size_t n) { char *a = d; const char *b = s; while (n--) *a++ = *b++; return d; }
void *memmove(void *d, const void *s, size_t n) { char *a = d; const char *b = s; if (a <= b) while (n--) *a++ = *b++; else while (n--) a[n] = b[n]; return d; }
void *memset(void *d, int c, size_t n) { volatile char *a = d; while (n--) *a++ = c; return d; }
int memcmp(const void *x, const void *y, size_t n) { const u8 *a = x, *b = y; for (; n--; a++, b++) if (*a != *b) return *a - *b; return 0; }
size_t strlen(const char *s) { const char *p = s; while (*p) p++; return p - s; }

static void say(const char *a, long v) {
    char m[200], *p = put(m, "nbpty: "); p = put(p, a); *p++ = ' '; if (v < 0) { *p++ = '-'; v = -v; } p = putnum(p, v); *p++ = '\n';
    SC(__NR_write, 2, m, p - m);
}
static int write_all(int fd, const char *b, long n) {
    while (n > 0) { long w = SC(__NR_write, fd, b, n); if (w == -EINTR || w == -EAGAIN) continue; if (w <= 0) return -1; b += w; n -= w; }
    return 0;
}
static long pid; static int status, done;
static void reap(void) { if (!done && SC(__NR_wait4, pid, &status, WNOHANG, 0) == pid) done = 1; }
// Input for the terminal. Its master is non-blocking, and a program that writes much (and reads its input only later) fills the terminal's
// input queue while it waits for its output to be taken: waiting for room without taking that output would never end. So while the
// queue is full, what the program writes is passed on meanwhile. Gives up when the program ended (its input is no use then) or the
// terminal broke; 0 when all was written or the rest is not needed, -1 when the relay has to end.
static int to_master(int m, const char *b, long n) {
    static char out[16384];
    while (n > 0) {
        long w = SC(__NR_write, m, b, n);
        if (w > 0) { b += w; n -= w; continue; }
        if (w == -EINTR) continue;
        if (w != -EAGAIN) return -1;
        struct pollfd q = { m, POLLIN | POLLOUT, 0 }; struct __kernel_timespec to = { 0, 250000000 };
        long r = SC(__NR_ppoll, &q, 1, &to, 0, 8);
        if (r < 0 && r != -EINTR) return -1;
        if (q.revents & POLLIN) {
            long k = SC(__NR_read, m, out, sizeof out);
            if (k > 0) { if (write_all(1, out, k)) return -1; }
            else if (k != -EAGAIN && k != -EINTR) return -1;
        } else if (q.revents & (POLLHUP | POLLERR)) return -1;
        if (!r) { reap(); if (done) return 0; }
    }
    return 0;
}
static void set_size(int m, int rows, int cols) {
    struct winsize w = { (unsigned short)rows, (unsigned short)cols, 0, 0 }; SC(__NR_ioctl, m, TIOCSWINSZ, &w);
}

__attribute__((noreturn)) void start(u64 *sp) {
    int argc = *sp; char **argv = (char **)(sp + 1), **envp = argv + argc + 1;
    if (argc < 4) { say("usage: libnbpty.so ROWS COLS PROGRAM [ARG...]", argc); SC(__NR_exit_group, 2); }
    const char *t = argv[1]; int rows = getnum(&t); t = argv[2]; int cols = getnum(&t);
    if (rows <= 0 || rows > 4000) rows = 24; if (cols <= 0 || cols > 4000) cols = 80;
    long m = SC(__NR_openat, AT_FDCWD, "/dev/ptmx", O_RDWR | O_NOCTTY | O_CLOEXEC);
    if (m < 0) { say("cannot open /dev/ptmx", m); SC(__NR_exit_group, 2); }
    int unlock = 0; unsigned n = 0;
    if (SC(__NR_ioctl, m, TIOCSPTLCK, &unlock) || SC(__NR_ioctl, m, TIOCGPTN, &n)) { say("cannot unlock the terminal", 0); SC(__NR_exit_group, 2); }
    struct termios tio;     // UTF-8 aware erase, as Termux does
    if (!SC(__NR_ioctl, m, TCGETS, &tio)) { tio.c_iflag |= IUTF8; SC(__NR_ioctl, m, TCSETS, &tio); }
    set_size(m, rows, cols);
    SC(__NR_fcntl, m, F_SETFL, O_RDWR | O_NONBLOCK);      // reads never block: a background program may keep the terminal open after the shell ended
    char slave[40]; putnum(put(slave, "/dev/pts/"), n);
    pid = SC(__NR_clone, SIGCHLD, 0, 0, 0, 0);
    if (pid < 0) { say("cannot fork", pid); SC(__NR_exit_group, 2); }
    if (pid == 0) {
        SC(__NR_setsid);
        long s = SC(__NR_openat, AT_FDCWD, slave, O_RDWR);          // the session leader's first terminal becomes its controlling one
        if (s < 0) { say("cannot open the terminal", s); SC(__NR_exit_group, 127); }
        SC(__NR_ioctl, s, TIOCSCTTY, 0);
        for (int i = 0; i < 3; i++) SC(__NR_dup3, s, i, 0);
        if (s > 2) SC(__NR_close, s);
        u64 none = 0; SC(__NR_rt_sigprocmask, 2 /* SIG_SETMASK */, &none, 0, 8);
        long r = SC(__NR_execve, argv[3], argv + 3, envp);
        say("cannot start the program", r); SC(__NR_exit_group, 127);
    }
    // relay
    static char buf[16384]; u8 frame[5]; int have = -1;     // have >= 0: inside a size frame
    int in_open = 1, closed = 0;     // closed: quarter seconds since the app closed the session
    for (;;) {
        struct pollfd p[2] = { { 0, POLLIN, 0 }, { (int)m, POLLIN, 0 } };
        struct __kernel_timespec to = { 0, 250000000 };
        long r = SC(__NR_ppoll, in_open ? p : p + 1, in_open ? 2 : 1, &to, 0, 8);
        if (r < 0 && r != -EINTR) break;
        if (in_open && (p[0].revents & (POLLIN | POLLHUP | POLLERR))) {
            long k = SC(__NR_read, 0, buf, sizeof buf);
            if (k <= 0) { in_open = 0; SC(__NR_kill, -pid, SIGHUP); SC(__NR_kill, -pid, SIGCONT); }      // the app closed the session; a stopped job (^Z) gets SIGHUP only once it runs again
            else {
                long o = 0, start_ = 0;
                for (long i = 0; i < k; i++) {
                    u8 c = buf[i];
                    if (have >= 0) { frame[have++] = c; if (have == 4) { set_size(m, frame[0] << 8 | frame[1], frame[2] << 8 | frame[3]); have = -1; } start_ = i + 1; continue; }
                    if (c == 0xff) { if (i > start_) { memmove(buf + o, buf + start_, i - start_); o += i - start_; } have = 0; start_ = i + 1; }
                }
                if (k > start_) { memmove(buf + o, buf + start_, k - start_); o += k - start_; }
                if (o && to_master(m, buf, o)) break;
            }
        }
        if (p[1].revents & POLLIN) {
            long k = SC(__NR_read, m, buf, sizeof buf);
            if (k > 0) { if (write_all(1, buf, k)) { SC(__NR_kill, -pid, SIGHUP); break; } continue; }
            if (k != -EINTR && k != -EAGAIN) break;          // EIO: nothing has the terminal open any more
        } else if (p[1].revents & (POLLHUP | POLLERR)) break;
        reap();
        if (!in_open && !done && !r && ++closed > 12) break;      // 3 s after SIGHUP the program still runs: on to SIGKILL below
        if (done) {      // the shell ended: what it wrote last is still to be read, then end even if a background program keeps the terminal
            long k; while ((k = SC(__NR_read, m, buf, sizeof buf)) > 0) if (write_all(1, buf, k)) break;
            break;
        }
    }
    if (!done) { SC(__NR_kill, -pid, SIGHUP); for (int i = 0; i < 40 && SC(__NR_wait4, pid, &status, WNOHANG, 0) == 0; i++) { struct __kernel_timespec z = { 0, 50000000 }; SC(__NR_nanosleep, &z, 0); }
                 if (SC(__NR_wait4, pid, &status, WNOHANG, 0) == 0) { SC(__NR_kill, -pid, SIGKILL); SC(__NR_wait4, pid, &status, 0, 0); } }
    int code = (status & 0x7f) ? 128 + (status & 0x7f) : (status >> 8) & 0xff;
    SC(__NR_exit_group, code); __builtin_unreachable();
}
asm(".globl _start\n_start: mov x29, xzr\n mov x30, xzr\n mov x0, sp\n and sp, x0, #~15\n b start\n");
