// A small strace for the phone: trace [-c] PROGRAM [ARG...]. Follows children; prints system calls with paths and results; -c only crashes.
#define _GNU_SOURCE
#include <elf.h>
#include <errno.h>
#include <signal.h>
#include <stdio.h>
#include <string.h>
#include <stdlib.h>
#include <sys/ptrace.h>
#include <sys/uio.h>
#include <sys/wait.h>
#include <unistd.h>
struct regs { unsigned long long x[31], sp, pc, ps; };
static void str(int p, unsigned long long a, char *b, int n) { struct iovec l = { b, n - 1 }, r = { (void *)a, n - 1 }; long g = a ? process_vm_readv(p, &l, 1, &r, 1, 0) : 0; b[g > 0 ? g : 0] = 0; for (char *q = b; *q; q++) if (*q < 32 || *q > 126) { *q = 0; break; } }
int main(int c, char **v) {
    int only = c > 1 && !strcmp(v[1], "-c"); v += 1 + only; int first = fork(); if (!first) { ptrace(PTRACE_TRACEME, 0, 0, 0); raise(SIGSTOP); execvp(*v, v); perror(*v); _exit(127); }
    int s, p; waitpid(first, &s, 0); ptrace(PTRACE_SETOPTIONS, first, 0, PTRACE_O_TRACESYSGOOD | PTRACE_O_TRACEFORK | PTRACE_O_TRACEVFORK | PTRACE_O_TRACECLONE | PTRACE_O_TRACEEXEC);
    int go = only ? PTRACE_CONT : PTRACE_SYSCALL, code = 0; ptrace(go, first, 0, 0); static struct { int in; char t[600]; } st[65536];
    while ((p = waitpid(-1, &s, __WALL)) > 0) {
        if (!WIFSTOPPED(s)) { if (p == first) code = WIFEXITED(s) ? WEXITSTATUS(s) : 128 + WTERMSIG(s); fprintf(stderr, "%d ended %d signal %d\n", p, WEXITSTATUS(s), WTERMSIG(s)); continue; }
        int sig = WSTOPSIG(s), give = 0; struct regs r; struct iovec i = { &r, sizeof r }; ptrace(PTRACE_GETREGSET, p, NT_PRSTATUS, &i); int k = p & 65535;
        if (sig == (SIGTRAP | 0x80)) {
            if (!st[k].in) { char a[200], b[200]; int n = r.x[8]; str(p, r.x[0], a, 200); str(p, r.x[1], b, 200); if (strlen(a) < 3) *a = 0; if (strlen(b) < 3) *b = 0; snprintf(st[k].t, 600, "%d %d(%llx \"%s\", %llx \"%s\", %llx, %llx)", p, n, r.x[0], a, r.x[1], b, r.x[2], r.x[3]); st[k].in = 1; }
            else { fprintf(stderr, "%s = %lld\n", st[k].t, r.x[0]); st[k].in = 0; }
        } else if (sig == SIGTRAP || (sig == SIGSTOP)) ;
        else { give = sig; if (sig == SIGSEGV || sig == SIGBUS || sig == SIGILL || sig == SIGABRT) {
            siginfo_t q; ptrace(PTRACE_GETSIGINFO, p, 0, &q); fprintf(stderr, "%d signal %d code %d addr %p pc %llx lr %llx sp %llx\n", p, sig, q.si_code, q.si_addr, r.pc, r.x[30], r.sp); for (int j = 0; j < 31; j++) fprintf(stderr, "x%d=%llx ", j, r.x[j]); fputc('\n', stderr);
            unsigned long long f = r.x[29], w[2]; for (int j = 0; j < 14 && f; j++) { struct iovec l = { w, 16 }, m = { (void *)f, 16 }; if (process_vm_readv(p, &l, 1, &m, 1, 0) != 16) break; fprintf(stderr, " frame %llx\n", w[1]); f = w[0]; }
            char n[40]; sprintf(n, "/proc/%d/maps", p); FILE *m = fopen(n, "r"); char *line = 0; size_t z = 0; while (m && getline(&line, &z, m) > 0) fputs(line, stderr); if (m) fclose(m); } }
        ptrace(go, p, 0, give);
    }
    return code;
}
