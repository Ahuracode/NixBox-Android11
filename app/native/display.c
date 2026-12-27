// The phone's side of the display: buffers the X driver draws into, shown on a surface without a copy, and input.
#include <errno.h>
#include <poll.h>
#include <pthread.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/un.h>
#include <unistd.h>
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
static AHardwareBuffer *buf[BUFS]; static int W, H, MHZ, stride, client = -1, server = -1, gen, onscreen = -1; static long frames;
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
static int make_buffers(int w, int h) {
    for (int i = 0; i < BUFS; i++) if (buf[i]) { AHardwareBuffer_release(buf[i]); buf[i] = 0; }
    onscreen = -1; gen++; W = w; H = h;
    AHardwareBuffer_Desc d = { .width = w, .height = h, .layers = 1, .format = AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM /* never BGRA: it aborts SurfaceFlinger */, .usage = AHARDWAREBUFFER_USAGE_CPU_READ_OFTEN | AHARDWAREBUFFER_USAGE_CPU_WRITE_OFTEN | AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE | AHARDWAREBUFFER_USAGE_COMPOSER_OVERLAY };
    for (int i = 0; i < BUFS; i++) { int r = AHardwareBuffer_allocate(&d, &buf[i]); if (r) { LOG("no screen buffer: %d", r); return 0; } }
    AHardwareBuffer_describe(buf[0], &d); stride = d.stride * 4; LOG("screen %dx%d, %d bytes a line", w, h, stride); return 1;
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
    ASurfaceTransaction *t = ASurfaceTransaction_create(); ASurfaceTransaction_setBuffer(t, sc, buf[i], -1); ASurfaceTransaction_setVisibility(t, sc, ASURFACE_TRANSACTION_VISIBILITY_SHOW);
    ASurfaceTransaction_setBufferTransparency(t, sc, ASURFACE_TRANSACTION_TRANSPARENCY_OPAQUE);
    ARect r = { m->b, m->c, m->b + m->d, m->c + m->e }; if (m->d > 0) ASurfaceTransaction_setDamageRegion(t, sc, &r, 1);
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
JNIEXPORT void JNICALL Java_org_nixbox_Native_surface(JNIEnv *e, jclass k, jobject surf, jint w, jint h, jint mhz) {
    pthread_mutex_lock(&mu); if (sc) { ASurfaceControl_release(sc); sc = 0; }
    if (surf) {
        ANativeWindow *win = ANativeWindow_fromSurface(e, surf); sc = ASurfaceControl_createFromWindow(win, "nixbox"); ANativeWindow_release(win); int keep = onscreen; MHZ = mhz;
        if (w != W || h != H) { if (make_buffers(w, h)) send_screen(); }
        else if (keep >= 0) { struct nb_msg m = { NB_SHOW, keep, 0, 0, w, h }; show(&m); }
    }
    pthread_mutex_unlock(&mu);
}
JNIEXPORT void JNICALL Java_org_nixbox_Native_send(JNIEnv *e, jclass k, jint t, jint a, jint b, jint c, jint d) { struct nb_msg m = { t, a, b, c, d }; pthread_mutex_lock(&mu); put_msg(&m); pthread_mutex_unlock(&mu); }
JNIEXPORT jlong JNICALL Java_org_nixbox_Native_frames(JNIEnv *e, jclass k) { return frames; }
