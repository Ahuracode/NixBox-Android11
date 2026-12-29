#pragma once
#include "sys.h"
#define PATHLEN 4096
#define ID_USER 1000            // the user nixbox
enum { RUID, EUID, SUID, RGID, EGID, SGID, IDS };
struct state {
    char root[128]; int rootlen;     // the root file system on the host, without a slash at the end
    char real[128]; int reallen;     // the same as the kernel names it (/data/user/0 and /data/data are one)
    char loader[256];                // this program
    char exe[PATHLEN];               // the guest's program, as the guest names it
    u32 id[IDS];                     // the identity programs believe to have
    u32 appuid;                      // the one they do have
    int debug;
    char *envids;                    // where NIXBOX= has the ids, so that others can read them from /proc/<pid>/environ
};
extern struct state S;
void die(const char *what, long err);
void logline(const char *a, const char *b, long v);
void install_filter(void);
void install_handler(void);
void write_ids(void);
long do_exec(int dirfd, const char *path, char **argv, char **envp, int flags, u64 mask);
// Host path of a guest path. Returns out, or the path itself when it is good as it is. *dirfd is changed when needed.
const char *host_path(char *out, int *dirfd, const char *path);
const char *behind(char *out, const char *host);
int fd_path(int fd, char *out, int size);
int strip_root(char *path, int len);   // host path to guest path, in place; the new length
long sysv(int nr, const long *a);
struct later;
long sem_call(int nr, const long *a, struct later *l);
long wait_again(struct later *l, u32 *word, u32 seen, long timeout);   // after the handler: FUTEX_WAIT with the program's mask, then the call again (trap.c)   // SysV semaphores and message queues (sysv.c)
int init_pid(void);                     // the pid of /usr/lib/nixbox/init, shown to programs as 1; 0 when it does not run
long hardware_open(const char *h, long flags);
void hardware_rewound(int fd);
