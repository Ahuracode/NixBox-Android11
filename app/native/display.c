// The phone's side of the display: buffers the X driver draws into, shown on a surface without a copy, and input.
#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <poll.h>
#include <pthread.h>
#include <sched.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/un.h>
#include <unistd.h>
#include <arm_neon.h>
#include <jni.h>
#include <android/hardware_buffer.h>
#include <android/log.h>
#include <android/native_window_jni.h>
#include <android/surface_control.h>
#include "../../xdriver/proto.h"
#define LOG(...) __android_log_print(ANDROID_LOG_INFO, "nixbox", __VA_ARGS__)
struct native_handle_head { int version, numFds, numInts, data[]; };
extern const struct native_handle_head *AHardwareBuffer_getNativeHandle(const AHardwareBuffer *);
#define BUFS 3
static pthread_mutex_t mu = PTHREAD_MUTEX_INITIALIZER;
/* At half size every pixel becomes four equal ones, here: stretched by Android, they would be blended and all edges blurred. */
static AHardwareBuffer *big[BUFS]; static ARect stale[BUFS]; /* what big[i] still lacks */
static AHardwareBuffer *buf[BUFS]; static int DIV = 1, SW, SH /* the surface; W and H are Linux's part of it */, W, H, MHZ, stride, bigstride, client = -1, server = -1, gen, onscreen = -1; static long frames;
static ASurfaceControl *sc;

static void put_msg(struct nb_msg *m) { if (client >= 0 && send(client, m, sizeof *m, MSG_NOSIGNAL) != sizeof *m) LOG("X does not read: %s", strerror(errno)); }
static void free_buf(int i) { struct nb_msg m = { NB_FREE, i }; put_msg(&m); }
static void send_screen(void) {
    if (client < 0 || !buf[0]) return;
    struct nb_msg m = { NB_SCREEN, W, H, stride, BUFS, MHZ }; int fds[BUFS]; for (int i = 0; i < BUFS; i++) fds[i] = AHardwareBuffer_getNativeHandle(buf[i])->data[0];
    char c[CMSG_SPACE(sizeof fds)]; memset(c, 0, sizeof c); struct iovec v = { &m, sizeof m }; struct msghdr h = { .msg_iov = &v, .msg_iovlen = 1, .msg_control = c, .msg_controllen = sizeof c };
    struct cmsghdr *x = CMSG_FIRSTHDR(&h); x->cmsg_level = SOL_SOCKET; x->cmsg_type = SCM_RIGHTS; x->cmsg_len = CMSG_LEN(sizeof fds); memcpy(CMSG_DATA(x), fds, sizeof fds);
    if (sendmsg(client, &h, MSG_NOSIGNAL) < 0) LOG("sending the screen: %s", strerror(errno));
}
static void join(ARect *a, ARect b) { if (a->right <= a->left) { *a = b; return; } if (b.left < a->left) a->left = b.left; if (b.top < a->top) a->top = b.top; if (b.right > a->right) a->right = b.right; if (b.bottom > a->bottom) a->bottom = b.bottom; }
static void twice(uint32_t *to, const uint32_t *from, int n) { for (; n >= 4; n -= 4, from += 4, to += 8) { uint32x4_t v = vld1q_u32(from); vst2q_u32(to, ((uint32x4x2_t){ { v, v } })); } for (; n > 0; n--, from++, to += 2) to[0] = to[1] = *from; }
/** Brings big[i] up to date with buf[i]. Returns 0 if that is not possible. */
static int enlarge(int i, ARect r, int *fence) {
    if (r.left < 0) r.left = 0; if (r.top < 0) r.top = 0; if (r.right > W) r.right = W; if (r.bottom > H) r.bottom = H;
    for (int k = 0; k < BUFS; k++) if (r.right > r.left && r.bottom > r.top) join(&stale[k], r);
    r = stale[i]; void *from, *to; *fence = -1; if (!big[i]) return 0; if (r.right <= r.left) return 1;
    if (AHardwareBuffer_lock(buf[i], AHARDWAREBUFFER_USAGE_CPU_READ_OFTEN, -1, 0, &from)) return 0;
    if (AHardwareBuffer_lock(big[i], AHARDWAREBUFFER_USAGE_CPU_WRITE_OFTEN, -1, 0, &to)) { AHardwareBuffer_unlock(buf[i], 0); return 0; }
    for (int y = r.top; y < r.bottom; y++) { const uint32_t *f = (void *)((char *)from + (size_t)y * stride); uint32_t *t = (void *)((char *)to + (size_t)y * 2 * bigstride); twice(t + r.left * 2, f + r.left, r.right - r.left); twice((void *)((char *)t + bigstride) + r.left * 8, f + r.left, r.right - r.left); }
    AHardwareBuffer_unlock(buf[i], 0); AHardwareBuffer_unlock(big[i], fence); stale[i] = (ARect){ 0 }; return 1;
}
static int make_buffers(int w, int h) {
    for (int i = 0; i < BUFS; i++) { if (buf[i]) { AHardwareBuffer_release(buf[i]); buf[i] = 0; } if (big[i]) { AHardwareBuffer_release(big[i]); big[i] = 0; } }
    onscreen = -1; gen++; W = w; H = h;
    AHardwareBuffer_Desc d = { .width = w, .height = h, .layers = 1, .format = AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM /* never BGRA: it aborts SurfaceFlinger */, .usage = AHARDWAREBUFFER_USAGE_CPU_READ_OFTEN | AHARDWAREBUFFER_USAGE_CPU_WRITE_OFTEN | AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE | AHARDWAREBUFFER_USAGE_COMPOSER_OVERLAY };
    for (int i = 0; i < BUFS; i++) { int r = AHardwareBuffer_allocate(&d, &buf[i]); if (r) { LOG("no screen buffer: %d", r); return 0; } }
    AHardwareBuffer_describe(buf[0], &d); stride = d.stride * 4;
    if (DIV == 2) { d.width = w * 2; d.height = h * 2; d.usage = AHARDWAREBUFFER_USAGE_CPU_WRITE_OFTEN | AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE | AHARDWAREBUFFER_USAGE_COMPOSER_OVERLAY;
        for (int i = 0; i < BUFS; i++) { stale[i] = (ARect){ 0, 0, w, h }; if (AHardwareBuffer_allocate(&d, &big[i])) { LOG("no large screen buffer"); big[i] = 0; } } if (big[0]) { AHardwareBuffer_describe(big[0], &d); bigstride = d.stride * 4; } }
    LOG("screen %dx%d, %d bytes a line", w, h, stride); return 1;
}
struct done { int gen, prev; ASurfaceControl *sc; };
static void complete(void *ctx, ASurfaceTransactionStats *st) {
    struct done *d = ctx; int f = d->prev >= 0 ? ASurfaceTransactionStats_getPreviousReleaseFenceFd(st, d->sc) : -1;
    if (f >= 0) { struct pollfd p = { f, POLLIN }; poll(&p, 1, 100); close(f); }
    pthread_mutex_lock(&mu); if (d->prev >= 0 && d->gen == gen) free_buf(d->prev); pthread_mutex_unlock(&mu); ASurfaceControl_release(d->sc); free(d);
}
static void show(const struct nb_msg *m) {
    int i = m->a; if (i < 0 || i >= BUFS || !buf[i]) return; frames++;
    if (!sc) { if (onscreen >= 0 && onscreen != i) free_buf(onscreen); onscreen = i; return; }
    ASurfaceTransaction *t = ASurfaceTransaction_create(); int fence = -1, sharp = DIV == 2 && enlarge(i, m->d > 0 ? (ARect){ m->b, m->c, m->b + m->d, m->c + m->e } : (ARect){ 0, 0, W, H }, &fence); ASurfaceTransaction_setBuffer(t, sc, sharp ? big[i] : buf[i], fence); ASurfaceTransaction_setVisibility(t, sc, ASURFACE_TRANSACTION_VISIBILITY_SHOW);
    if (DIV > 1 && !sharp) { ARect from = { 0, 0, W, H }, to = { 0, 0, SW, SH }; ASurfaceTransaction_setGeometry(t, sc, &from, &to, 0); }
    ASurfaceTransaction_setBufferTransparency(t, sc, ASURFACE_TRANSACTION_TRANSPARENCY_OPAQUE);
    int z = sharp ? 2 : 1; ARect r = { m->b * z, m->c * z, (m->b + m->d) * z, (m->c + m->e) * z }; if (m->d > 0) ASurfaceTransaction_setDamageRegion(t, sc, &r, 1);
    // Untouched, the phone slows its screen to 60 or 30 Hz and every program with it. Android forgets this wish by itself when no more pictures come.
    if (MHZ > 0) ASurfaceTransaction_setFrameRate(t, sc, MHZ / 1000.f, ANATIVEWINDOW_FRAME_RATE_COMPATIBILITY_DEFAULT);
    struct done *d = malloc(sizeof *d); *d = (struct done){ gen, onscreen == i ? -1 : onscreen, sc }; ASurfaceControl_acquire(sc); ASurfaceTransaction_setOnComplete(t, d, complete);
    onscreen = i; ASurfaceTransaction_apply(t); ASurfaceTransaction_delete(t);
}
static void *serve(void *arg) {
    for (;;) {
        int c = accept4(server, 0, 0, SOCK_CLOEXEC); if (c < 0) { if (errno == EINTR) continue; LOG("accept: %s", strerror(errno)); return 0; }
        LOG("X connected"); pthread_mutex_lock(&mu); client = c; onscreen = -1; send_screen(); pthread_mutex_unlock(&mu);
        struct nb_msg m; size_t got = 0; ssize_t r;
        while ((r = recv(c, (char *)&m + got, sizeof m - got, 0)) > 0) { if ((got += r) < sizeof m) continue; got = 0; pthread_mutex_lock(&mu); if (m.type == NB_SHOW) show(&m); pthread_mutex_unlock(&mu); }
        LOG("X left"); pthread_mutex_lock(&mu); client = -1; close(c); pthread_mutex_unlock(&mu);
    }
}
JNIEXPORT jboolean JNICALL Java_org_nixbox_Native_listen(JNIEnv *e, jclass k, jstring path) {
    if (server >= 0) return 1; const char *p = (*e)->GetStringUTFChars(e, path, 0); struct sockaddr_un a = { AF_UNIX }; strncpy(a.sun_path, p, sizeof a.sun_path - 1); unlink(p); (*e)->ReleaseStringUTFChars(e, path, p);
    int s = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0); if (bind(s, (void *)&a, sizeof a) || listen(s, 1)) { LOG("%s: %s", a.sun_path, strerror(errno)); close(s); return 0; }
    server = s; pthread_t t; pthread_create(&t, 0, serve, 0); return 1;
}
JNIEXPORT void JNICALL Java_org_nixbox_Native_surface(JNIEnv *e, jclass k, jobject surf, jint w, jint h, jint mhz, jint divide) {
    pthread_mutex_lock(&mu); if (sc) { ASurfaceControl_release(sc); sc = 0; }
    if (surf) {
        ANativeWindow *win = ANativeWindow_fromSurface(e, surf); sc = ASurfaceControl_createFromWindow(win, "nixbox"); ANativeWindow_release(win); int keep = onscreen; MHZ = mhz; SW = w; SH = h; DIV = divide > 1 ? divide : 1; w /= DIV; h /= DIV;
        if (w != W || h != H) { if (make_buffers(w, h)) send_screen(); }
        else if (keep >= 0) { struct nb_msg m = { NB_SHOW, keep, 0, 0, w, h }; show(&m); }
    }
    pthread_mutex_unlock(&mu);
}
JNIEXPORT void JNICALL Java_org_nixbox_Native_send(JNIEnv *e, jclass k, jint t, jint a, jint b, jint c, jint d) { struct nb_msg m = { t, a, b, c, d }; pthread_mutex_lock(&mu); if (t == NB_TOUCH) { m.c /= DIV; m.d /= DIV; } else if (t == NB_MOVE) { m.a /= DIV; m.b /= DIV; } put_msg(&m); pthread_mutex_unlock(&mu); }
JNIEXPORT jlong JNICALL Java_org_nixbox_Native_frames(JNIEnv *e, jclass k) { return frames; }
// The sleep counter of a processor stands still until it wakes, so this visits each in turn.
JNIEXPORT void JNICALL Java_org_nixbox_Native_idle(JNIEnv *e, jclass k, jlongArray out) {
    int n = (*e)->GetArrayLength(e, out); cpu_set_t mine; int back = !sched_getaffinity(0, sizeof mine, &mine);
    for (int i = 0; i < n; i++) {
        cpu_set_t one; CPU_ZERO(&one); CPU_SET(i, &one); sched_setaffinity(0, sizeof one, &one); jlong sum = -1;
        for (int s = 0; s < 10; s++) { char p[80], b[24]; snprintf(p, sizeof p, "/sys/devices/system/cpu/cpu%d/cpuidle/state%d/time", i, s); int f = open(p, O_RDONLY | O_CLOEXEC); if (f < 0) break; ssize_t r = read(f, b, sizeof b - 1); close(f); if (r <= 0) break; b[r] = 0; sum = (sum < 0 ? 0 : sum) + atoll(b); }
        (*e)->SetLongArrayRegion(e, out, i, 1, &sum);
    }
    if (back) sched_setaffinity(0, sizeof mine, &mine);
}
