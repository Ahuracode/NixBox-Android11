// Fills the pictures of Linux programs that opened /dev/video0 or 1 (see core/camera.h) from the phone's camera.
#include <errno.h>
#include <linux/futex.h>
#include <pthread.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <sys/un.h>
#include <time.h>
#include <unistd.h>
#include <jni.h>
#include <android/log.h>
#include "../../core/camera.h"
#define LOG(...) __android_log_print(ANDROID_LOG_INFO, "nixbox", __VA_ARGS__)
struct session { struct nb_camera *c; size_t size; unsigned gen, w, h, fourcc, step, count; };
static unsigned long now_us(void) { struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t); return t.tv_sec * 1000000ul + t.tv_nsec / 1000; }

// Waits for a program to start streaming. What it sent is checked here once and then kept, for the program can change it any time.
static int server = -1;
JNIEXPORT jlong JNICALL Java_org_nixbox_Native_camera(JNIEnv *e, jclass k, jstring path) {
    if (server < 0) {
        const char *p = (*e)->GetStringUTFChars(e, path, 0); struct sockaddr_un a = { AF_UNIX }; strncpy(a.sun_path, p, sizeof a.sun_path - 1); unlink(p); (*e)->ReleaseStringUTFChars(e, path, p);
        int s = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0); if (bind(s, (void *)&a, sizeof a) || listen(s, 8)) { LOG("%s: %s", a.sun_path, strerror(errno)); close(s); return -1; } server = s;
    }
    for (;;) {
        int s = accept4(server, 0, 0, SOCK_CLOEXEC); if (s < 0) { if (errno == EINTR) continue; return -1; }
        struct timeval tv = { 1 }; setsockopt(s, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof tv);
        char x, g[CMSG_SPACE(4)]; struct iovec v = { &x, 1 }; struct msghdr m = { .msg_iov = &v, .msg_iovlen = 1, .msg_control = g, .msg_controllen = sizeof g }; ssize_t n = recvmsg(s, &m, MSG_CMSG_CLOEXEC); close(s);
        struct cmsghdr *h = n > 0 ? CMSG_FIRSTHDR(&m) : 0; if (!h || h->cmsg_type != SCM_RIGHTS || h->cmsg_len != CMSG_LEN(4)) continue; int fd; memcpy(&fd, CMSG_DATA(h), 4);
        struct stat st; struct nb_camera *c = MAP_FAILED; if (!fstat(fd, &st) && st.st_size > NB_CAM_AT) c = mmap(0, st.st_size, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0); close(fd); if (c == MAP_FAILED) continue;
        struct session t = { c, st.st_size, c->gen, c->w, c->h, c->fourcc, c->step, c->count }; unsigned long need = (unsigned long)t.w * t.h * 2;
        if (c->magic != NB_CAM_MAGIC || !t.count || t.count > NB_CAM_BUFS || t.w > 4096 || t.h > 4096 || !t.w || !t.h || (t.w | t.h) & 1 || (t.fourcc != 0x56595559 && (need = need * 3 / 4, 0)) || t.step < need || NB_CAM_AT + (unsigned long)t.step * t.count > t.size) { munmap(c, st.st_size); continue; }
        struct session *r = malloc(sizeof *r); *r = t; return (jlong)r;
    }
}
JNIEXPORT jint JNICALL Java_org_nixbox_Native_cameraInfo(JNIEnv *e, jclass k, jlong s, jint what) { struct session *t = (void *)s; return what == 0 ? (int)t->c->cam : what == 1 ? t->w : t->h; }
static int live(struct session *t) { return t->c->streaming && t->c->gen == t->gen && now_us() / 1000 - t->c->beat < 3000; }
JNIEXPORT jboolean JNICALL Java_org_nixbox_Native_cameraLive(JNIEnv *e, jclass k, jlong s) { return live((void *)s); }
JNIEXPORT void JNICALL Java_org_nixbox_Native_cameraEnd(JNIEnv *e, jclass k, jlong s) { struct session *t = (void *)s; __sync_bool_compare_and_swap(&t->c->served, t->gen, 0); munmap(t->c, t->size); free(t); }

// Turns, crops and scales one picture of sw x sh, so that it is upright and fills w x h.
struct plane { const unsigned char *p; int line, px; };
static void map(int *ox, int *oy, int w, int h, int sw, int sh, int turn, int line, int px) {
    int uw = turn % 180 ? sh : sw, uh = turn % 180 ? sw : sh, cw = uw, ch = (long)uw * h / w; if (ch > uh) { ch = uh; cw = (long)uh * w / h; } int cx = (uw - cw) / 2, cy = (uh - ch) / 2;
    for (int x = 0; x < w; x++) { int u = cx + (2 * x + 1) * cw / (2 * w); ox[x] = turn == 0 ? u * px : turn == 180 ? (sw - 1 - u) * px : turn == 90 ? (sh - 1 - u) * line : u * line; }
    for (int y = 0; y < h; y++) { int v = cy + (2 * y + 1) * ch / (2 * h); oy[y] = turn == 0 ? v * line : turn == 180 ? (sh - 1 - v) * line : turn == 90 ? v * px : (sw - 1 - v) * px; }
}
static void copy(unsigned char *d, int dline, int dpx, const unsigned char *s, const int *ox, const int *oy, int w, int h) { for (int y = 0; y < h; y++, d += dline) { const unsigned char *q = s + oy[y]; for (int x = 0; x < w; x++) d[x * dpx] = q[ox[x]]; } }
JNIEXPORT jboolean JNICALL Java_org_nixbox_Native_cameraFrame(JNIEnv *e, jclass k, jlong s, jobject jy, jobject ju, jobject jv, jint yl, jint cl, jint cp, jint sw, jint sh, jint turn) {
    struct session *t = (void *)s; struct nb_camera *c = t->c; if (!live(t)) return 0; int n = -1;
    for (unsigned i = 0; i < t->count; i++) if (c->b[i].state == NB_QUEUED && (n < 0 || (int)(c->b[i].order - c->b[n].order) < 0)) n = i;
    if (n < 0) return 1;                                  // the program is slow: this one is left out
    unsigned long us = now_us(); __sync_synchronize();
    unsigned char *d = (unsigned char *)c + NB_CAM_AT + (size_t)t->step * n; int w = t->w, h = t->h, *o = malloc((w + h) * 4 * sizeof *o), *ox = o, *oy = o + w, *cx = oy + h, *cy = cx + w;
    const unsigned char *Y = (*e)->GetDirectBufferAddress(e, jy), *U = (*e)->GetDirectBufferAddress(e, ju), *V = (*e)->GetDirectBufferAddress(e, jv);
    map(ox, oy, w, h, sw, sh, turn, yl, 1);
    if (t->fourcc == 0x56595559) { map(cx, cy, w / 2, h, sw / 2, sh / 2, turn, cl, cp); copy(d, w * 2, 2, Y, ox, oy, w, h); copy(d + 1, w * 2, 4, U, cx, cy, w / 2, h); copy(d + 3, w * 2, 4, V, cx, cy, w / 2, h); }
    else {
        map(cx, cy, w / 2, h / 2, sw / 2, sh / 2, turn, cl, cp); copy(d, w, 1, Y, ox, oy, w, h); unsigned char *q = d + w * h;
        if (t->fourcc == 0x3231564e) { copy(q, w, 2, U, cx, cy, w / 2, h / 2); copy(q + 1, w, 2, V, cx, cy, w / 2, h / 2); }
        else { copy(q, w / 2, 1, U, cx, cy, w / 2, h / 2); copy(q + w * h / 4, w / 2, 1, V, cx, cy, w / 2, h / 2); }
    }
    free(o); if (c->gen != t->gen) return 0; c->b[n].us = us; c->b[n].sequence = c->pictures++; __sync_synchronize(); c->b[n].state = NB_DONE; __sync_fetch_and_add(&c->bell, 1); syscall(__NR_futex, &c->bell, FUTEX_WAKE, 1 << 30, 0, 0, 0); return 1;
}
