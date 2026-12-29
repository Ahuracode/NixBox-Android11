#define _GNU_SOURCE
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <errno.h>
#include <signal.h>
#include <unistd.h>
#include <time.h>
#include <sys/ipc.h>
#include <sys/sem.h>
#include <sys/msg.h>
#include <sys/wait.h>
#include <sys/shm.h>
#include <pthread.h>
static int fails;
#define CHECK(c, ...) do { if (!(c)) { fails++; printf("FAIL %s:%d ", __FILE__, __LINE__); printf(__VA_ARGS__); printf("\n"); } } while (0)
static double now(void) { struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t); return t.tv_sec + t.tv_nsec / 1e9; }
static void on_alarm(int s) { (void)s; }
// a semaphore as a mutex around a counter in shared memory: processes and threads at once; any lost update shows
static int mx; static volatile long *counter;
static void bump(int n) { struct sembuf p = { 0, -1, 0 }, v = { 0, 1, 0 }; for (int i = 0; i < n; i++) { semop(mx, &p, 1); long c = *counter; for (volatile int k = 0; k < 20; k++) { } *counter = c + 1; semop(mx, &v, 1); } }
static void *thread_bump(void *x) { bump((int)(long)x); return 0; }
int main(void) {
    // semaphores
    int s = semget(IPC_PRIVATE, 2, IPC_CREAT | 0600); CHECK(s >= 0, "semget %d", errno);
    CHECK(semctl(s, 0, SETVAL, 3) == 0 && semctl(s, 0, GETVAL) == 3, "setval");
    struct sembuf two[2] = { { 0, -2, 0 }, { 1, 1, 0 } }; CHECK(semop(s, two, 2) == 0, "semop %d", errno);
    CHECK(semctl(s, 0, GETVAL) == 1 && semctl(s, 1, GETVAL) == 1, "values after semop");
    struct sembuf no[2] = { { 1, 1, 0 }, { 0, -5, IPC_NOWAIT } }; CHECK(semop(s, no, 2) == -1 && errno == EAGAIN && semctl(s, 1, GETVAL) == 1, "all or nothing");
    struct timespec ts = { 0, 300000000 }; struct sembuf w = { 0, -2, 0 }; double t0 = now();
    CHECK(semtimedop(s, &w, 1, &ts) == -1 && errno == EAGAIN && now() - t0 > 0.25, "semtimedop timeout %d %.2f", errno, now() - t0);
    pid_t c = fork(); if (!c) { usleep(400000); struct sembuf up = { 0, 1, 0 }; semop(s, &up, 1); _exit(0); }
    t0 = now(); CHECK(semop(s, &w, 1) == 0 && now() - t0 > 0.3, "blocking semop woken by another process (%.2f s)", now() - t0); waitpid(c, 0, 0);
    struct sigaction sa; memset(&sa, 0, sizeof sa); sa.sa_handler = on_alarm; sigaction(SIGALRM, &sa, 0); alarm(1);
    CHECK(semop(s, &w, 1) == -1 && errno == EINTR, "a signal interrupts a waiting semop (%d)", errno);
    unsigned short all[2] = { 7, 9 }, back[2]; CHECK(semctl(s, 0, SETALL, all) == 0 && semctl(s, 0, GETALL, back) == 0 && back[0] == 7 && back[1] == 9, "setall/getall");
    struct semid_ds ds; CHECK(semctl(s, 0, IPC_STAT, &ds) == 0 && ds.sem_nsems == 2, "ipc_stat");
    CHECK(semctl(s, 5, GETVAL) == -1 && errno == EINVAL, "bad index");
    c = fork(); if (!c) { struct sembuf z = { 0, -100, 0 }; int r = semop(s, &z, 1); _exit(r == -1 && errno == EIDRM ? 0 : 1); }
    usleep(300000); CHECK(semctl(s, 0, IPC_RMID) == 0, "rmid"); int st; waitpid(c, &st, 0); CHECK(WIFEXITED(st) && WEXITSTATUS(st) == 0, "a waiter gets EIDRM on removal");
    CHECK(semget(1234, 1, IPC_CREAT | 0600) == semget(1234, 1, 0), "key");
    CHECK(semget(1234, 1, IPC_CREAT | IPC_EXCL | 0600) == -1 && errno == EEXIST, "excl");
    semctl(semget(1234, 1, 0), 0, IPC_RMID);
    // message queues
    int q = msgget(IPC_PRIVATE, IPC_CREAT | 0600); CHECK(q >= 0, "msgget %d", errno);
    struct { long type; char text[64]; } m = { 2, "two" }, r;
    CHECK(msgsnd(q, &m, 4, 0) == 0, "msgsnd"); m.type = 1; strcpy(m.text, "one"); CHECK(msgsnd(q, &m, 4, 0) == 0, "msgsnd 2"); m.type = 3; strcpy(m.text, "three"); msgsnd(q, &m, 6, 0);
    CHECK(msgrcv(q, &r, 64, 1, 0) == 4 && r.type == 1 && !strcmp(r.text, "one"), "by type");
    CHECK(msgrcv(q, &r, 64, -3, 0) == 4 && r.type == 2, "lowest type <= 3");
    CHECK(msgrcv(q, &r, 2, 0, 0) == -1 && errno == E2BIG, "e2big");
    CHECK(msgrcv(q, &r, 2, 0, MSG_NOERROR) == 2 && r.type == 3, "noerror cuts");
    CHECK(msgrcv(q, &r, 64, 0, IPC_NOWAIT) == -1 && errno == ENOMSG, "nowait empty");
    c = fork(); if (!c) { usleep(300000); struct { long type; char t[8]; } x = { 9, "late" }; msgsnd(q, &x, 5, 0); _exit(0); }
    t0 = now(); CHECK(msgrcv(q, &r, 64, 9, 0) == 5 && !strcmp(r.text, "late") && now() - t0 > 0.2, "blocking msgrcv woken"); waitpid(c, 0, 0);
    static char big[8192]; struct { long type; char t[8192]; } *b = malloc(sizeof *b); b->type = 1; memcpy(b->t, big, 8192);
    int sent = 0; while (msgsnd(q, b, 8192, IPC_NOWAIT) == 0) sent++; CHECK(sent == 2 && errno == EAGAIN, "qbytes 16384 (%d sent)", sent);
    struct msqid_ds qs; CHECK(msgctl(q, IPC_STAT, &qs) == 0 && qs.msg_qnum == 2 && qs.__msg_cbytes == 16384, "msq stat %lu", (unsigned long)qs.msg_qnum);
    c = fork(); if (!c) { usleep(300000); msgrcv(q, b, 8192, 0, 0); _exit(0); }
    t0 = now(); CHECK(msgsnd(q, b, 8192, 0) == 0 && now() - t0 > 0.2, "a full queue: msgsnd waits for room"); waitpid(c, 0, 0);
    CHECK(msgctl(q, IPC_RMID, 0) == 0 && msgsnd(q, &m, 4, 0) == -1, "rmid");
    // stress: 4 processes with 3 threads each, 1500 rounds each
    mx = semget(IPC_PRIVATE, 1, IPC_CREAT | 0600); semctl(mx, 0, SETVAL, 1);
    int sh = shmget(IPC_PRIVATE, 4096, IPC_CREAT | 0600); counter = shmat(sh, 0, 0); *counter = 0;
    pid_t kids[4]; for (int k = 0; k < 4; k++) if (!(kids[k] = fork())) { pthread_t t[3]; for (int i = 0; i < 3; i++) pthread_create(&t[i], 0, thread_bump, (void *)1500L); for (int i = 0; i < 3; i++) pthread_join(t[i], 0); _exit(0); }
    for (int k = 0; k < 4; k++) waitpid(kids[k], 0, 0);
    CHECK(*counter == 4 * 3 * 1500, "stress: %ld of %d increments", *counter, 4 * 3 * 1500);
    semctl(mx, 0, IPC_RMID); shmdt((void *)counter); shmctl(sh, IPC_RMID, 0);
    printf("%s\n", fails ? "sysv: FAILED" : "sysv: all passed"); return fails != 0;
}
