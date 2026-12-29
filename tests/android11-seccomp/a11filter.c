// a11filter PROGRAM [ARG...]: runs PROGRAM under the seccomp filter Android 11's zygote gives every arm64 app (allowed.h, made by
// gen.py from bionic android11-release): calls it does not allow raise SIGSYS (SECCOMP_RET_TRAP), as on the phone. NixBox's own
// filter and SIGSYS handler then run on top of it, as they do in the app. Linux test hosts only; build: cc -O2 -static -o a11filter a11filter.c
#include <stddef.h>
#include <stdio.h>
#include <unistd.h>
#include <sys/prctl.h>
#include <linux/audit.h>
#include <linux/filter.h>
#include <linux/seccomp.h>
#include "allowed.h"
int main(int argc, char **argv) {
    enum { N = sizeof allowed / sizeof *allowed };
    struct sock_filter f[2 * N + 8]; int n = 0;
    f[n++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, arch));
    f[n++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, AUDIT_ARCH_AARCH64, 1, 0);
    f[n++] = (struct sock_filter)BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_TRAP);
    f[n++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, nr));
    for (int i = 0; i < N; i++) {     // equal: the next instruction allows; else it is skipped
        f[n++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, allowed[i], 0, 1);
        f[n++] = (struct sock_filter)BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW);
    }
    f[n++] = (struct sock_filter)BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_TRAP);
    struct sock_fprog p = { (unsigned short)n, f };
    if (argc < 2) { fprintf(stderr, "usage: a11filter PROGRAM [ARG...]\n"); return 2; }
    if (prctl(PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0) || prctl(PR_SET_SECCOMP, SECCOMP_MODE_FILTER, &p)) { perror("a11filter: seccomp"); return 2; }
    execv(argv[1], argv + 1); perror("a11filter: exec"); return 127;
}
