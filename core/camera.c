// Cameras: /dev/video0 (front) and /dev/video1 (back) as Video4Linux devices. Android gives apps no such devices, so the calls are
// answered here on a memory file, which the app fills from the phone's camera while a program streams.
#include "nixbox.h"
#include "camera.h"
#include <linux/videodev2.h>
#include <linux/memfd.h>
#include <linux/futex.h>
#include <linux/time.h>
struct msg { void *name; int namelen; struct iovec *iov; u64 iovlen; void *control; u64 controllen; u32 flags; };

int camera_name(const char *h) { const char *r = inside(h, S.root); if (!r) r = inside(h, S.real); if (!r) return -1; r = after(r, "/dev/video"); return r && (*r == '0' || *r == '1') && !r[1] ? *r - '0' : -1; }
long camera_open(int cam, long flags) {
    long fd = SC(__NR_memfd_create, "video", flags & O_CLOEXEC ? MFD_CLOEXEC : 0); if (fd < 0) return fd;
    struct nb_camera c; memset(&c, 0, sizeof c); c.magic = NB_CAM_MAGIC; c.cam = cam; c.w = 640; c.h = 480; c.fourcc = V4L2_PIX_FMT_YUV420; c.line = 640; c.size = 460800;
    long r = SC(__NR_ftruncate, fd, NB_CAM_AT); if (!r) r = SC(__NR_pwrite64, fd, &c, sizeof c, 0); if (r < 0) { SC(__NR_close, fd); return r; }
    if (flags & O_NONBLOCK) SC(__NR_fcntl, fd, F_SETFL, O_NONBLOCK); return fd;
}
static u64 now_us(void) { struct __kernel_timespec t; SC(__NR_clock_gettime, 1, &t); return t.tv_sec * 1000000ul + t.tv_nsec / 1000; }
static void attach(struct nb_camera *c, int fd) {        // ask the app for pictures
    long s = SC(__NR_socket, 1, 1 | O_CLOEXEC, 0); if (s < 0) return;
    struct { u16 f; char p[108]; } a = { 1 }; int n = put(put(a.p, S.root), "/run/nixbox/camera") - (char *)&a + 1;
    struct { u64 len; int level, type, fd, pad; } g = { 20, 1, 1, fd, 0 }; char x = 0; struct iovec v = { &x, 1 }; struct msg m = { 0, 0, &v, 1, &g, sizeof g, 0 };
    c->served = c->gen; long r = SC(__NR_connect, s, &a, n); if (!r) r = SC(__NR_sendmsg, s, &m, 0x4000); if (r < 0) c->served = 0; SC(__NR_close, s);
}
static const u16 sizes[][2] = { { 640, 480 }, { 1280, 720 }, { 1920, 1080 }, { 320, 240 }, { 720, 1280 } };
static const u32 formats[] = { V4L2_PIX_FMT_YUV420, V4L2_PIX_FMT_NV12, V4L2_PIX_FMT_YUYV };
#define COUNT(x) (int)(sizeof x / sizeof *x)
static int known(u32 f) { for (int i = 0; i < COUNT(formats); i++) if (formats[i] == f) return 1; return 0; }
static void fit(struct v4l2_pix_format *p) {
    int best = 0; u32 off = ~0u;
    for (int i = 0; i < COUNT(sizes); i++) { int dw = (int)p->width - sizes[i][0], dh = (int)p->height - sizes[i][1]; u32 d = (dw < 0 ? -dw : dw) + (dh < 0 ? -dh : dh); if (p->width > 65535 || p->height > 65535) d = i == 2 ? 0 : 1; if (d < off) { off = d; best = i; } }
    u32 f = known(p->pixelformat) ? p->pixelformat : formats[0], w = sizes[best][0], h = sizes[best][1]; memset(p, 0, sizeof *p);
    p->width = w; p->height = h; p->pixelformat = f; p->field = V4L2_FIELD_NONE; p->colorspace = V4L2_COLORSPACE_SRGB; p->bytesperline = f == V4L2_PIX_FMT_YUYV ? w * 2 : w; p->sizeimage = f == V4L2_PIX_FMT_YUYV ? w * h * 2 : w * h * 3 / 2;
}
static void show(struct nb_camera *c, struct v4l2_buffer *b, u32 i) {
    u32 st = c->b[i].state; u32 type = b->type; memset(b, 0, sizeof *b); b->type = type; b->index = i; b->memory = V4L2_MEMORY_MMAP; b->length = c->size; b->m.offset = NB_CAM_AT + i * c->step; b->field = V4L2_FIELD_NONE;
    b->flags = V4L2_BUF_FLAG_MAPPED | V4L2_BUF_FLAG_TIMESTAMP_MONOTONIC | (st == NB_QUEUED ? V4L2_BUF_FLAG_QUEUED : st == NB_DONE ? V4L2_BUF_FLAG_DONE : 0);
    b->bytesused = c->size; b->sequence = c->b[i].sequence; b->timestamp.tv_sec = c->b[i].us / 1000000; b->timestamp.tv_usec = c->b[i].us % 1000000;
}
static long dequeue(struct nb_camera *c, struct v4l2_buffer *b, int fd, u64 mask) {
    if (b->type != V4L2_BUF_TYPE_VIDEO_CAPTURE || !c->streaming) return -EINVAL;
    int wait = !(SC(__NR_fcntl, fd, F_GETFL) & O_NONBLOCK);
    // A memory file always looks readable to poll. So a program that does not want to wait still waits a little here, or it would spin.
    for (int turn = 0;; turn++) {
        u32 bell = c->bell; int k = -1; c->beat = now_us() / 1000; __sync_synchronize();
        for (u32 i = 0; i < c->count; i++) if (c->b[i].state == NB_DONE && (k < 0 || (int)(c->b[i].sequence - c->b[k].sequence) < 0)) k = i;
        if (k >= 0) { c->b[k].state = NB_MINE; show(c, b, k); return 0; }
        if (c->served != c->gen) attach(c, fd);
        if (!wait && turn) return -EAGAIN;
        u64 pend = 0; SC(__NR_rt_sigpending, &pend, 8); if (pend & ~mask) return -EINTR;
        struct __kernel_timespec t = { 0, 100000000 }; SC(__NR_futex, &c->bell, FUTEX_WAIT, bell, &t);
        if (!c->streaming) return -EINVAL;
    }
}
static long answer(struct nb_camera *c, int fd, u32 cmd, void *arg, u64 mask) {
    switch (cmd) {
    case VIDIOC_QUERYCAP: { struct v4l2_capability *q = arg; memset(q, 0, sizeof *q); put((char *)q->driver, "nixbox"); put((char *)q->card, c->cam ? "Back Camera" : "Front Camera"); put((char *)q->bus_info, c->cam ? "platform:nixbox-1" : "platform:nixbox-0");
        q->version = 7 << 16 | 4 << 8; q->device_caps = V4L2_CAP_VIDEO_CAPTURE | V4L2_CAP_STREAMING | V4L2_CAP_EXT_PIX_FORMAT; q->capabilities = q->device_caps | V4L2_CAP_DEVICE_CAPS; return 0; }
    case VIDIOC_ENUM_FMT: { struct v4l2_fmtdesc *f = arg; if (f->type != V4L2_BUF_TYPE_VIDEO_CAPTURE || f->index >= COUNT(formats)) return -EINVAL; static const char *const n[] = { "Planar YUV 4:2:0", "Y/UV 4:2:0", "YUYV 4:2:2" };
        f->flags = 0; memset(f->description, 0, sizeof f->description); put((char *)f->description, n[f->index]); f->pixelformat = formats[f->index]; return 0; }
    case VIDIOC_ENUM_FRAMESIZES: { struct v4l2_frmsizeenum *f = arg; if (f->index >= COUNT(sizes) || !known(f->pixel_format)) return -EINVAL; f->type = V4L2_FRMSIZE_TYPE_DISCRETE; f->discrete.width = sizes[f->index][0]; f->discrete.height = sizes[f->index][1]; return 0; }
    case VIDIOC_ENUM_FRAMEINTERVALS: { struct v4l2_frmivalenum *f = arg; int ok = 0; for (int i = 0; i < COUNT(sizes); i++) ok |= f->width == sizes[i][0] && f->height == sizes[i][1];
        if (f->index || !ok || !known(f->pixel_format)) return -EINVAL; f->type = V4L2_FRMIVAL_TYPE_DISCRETE; f->discrete.numerator = 1; f->discrete.denominator = 30; return 0; }
    case VIDIOC_G_FMT: case VIDIOC_S_FMT: case VIDIOC_TRY_FMT: { struct v4l2_format *f = arg; if (f->type != V4L2_BUF_TYPE_VIDEO_CAPTURE) return -EINVAL; struct v4l2_pix_format *p = &f->fmt.pix;
        if (cmd == VIDIOC_G_FMT) { p->width = c->w; p->height = c->h; p->pixelformat = c->fourcc; } fit(p); if (cmd != VIDIOC_S_FMT) return 0; if (c->count) return -EBUSY;
        c->w = p->width; c->h = p->height; c->fourcc = p->pixelformat; c->line = p->bytesperline; c->size = p->sizeimage; return 0; }
    case VIDIOC_G_PARM: case VIDIOC_S_PARM: { struct v4l2_streamparm *p = arg; if (p->type != V4L2_BUF_TYPE_VIDEO_CAPTURE) return -EINVAL; memset(&p->parm, 0, sizeof p->parm); p->parm.capture.capability = V4L2_CAP_TIMEPERFRAME; p->parm.capture.timeperframe.numerator = 1; p->parm.capture.timeperframe.denominator = 30; p->parm.capture.readbuffers = 4; return 0; }
    case VIDIOC_ENUMINPUT: { struct v4l2_input *i = arg; if (i->index) return -EINVAL; memset(i, 0, sizeof *i); put((char *)i->name, "Camera"); i->type = V4L2_INPUT_TYPE_CAMERA; return 0; }
    case VIDIOC_G_INPUT: *(int *)arg = 0; return 0;
    case VIDIOC_S_INPUT: return *(int *)arg ? -EINVAL : 0;
    case VIDIOC_G_PRIORITY: *(u32 *)arg = V4L2_PRIORITY_DEFAULT; return 0;
    case VIDIOC_S_PRIORITY: return 0;
    case VIDIOC_REQBUFS: { struct v4l2_requestbuffers *q = arg; q->capabilities = V4L2_BUF_CAP_SUPPORTS_MMAP; q->flags = 0; if (q->type != V4L2_BUF_TYPE_VIDEO_CAPTURE || q->memory != V4L2_MEMORY_MMAP) return -EINVAL; if (c->streaming) return -EBUSY;
        if (q->count > NB_CAM_BUFS) q->count = NB_CAM_BUFS; if (q->count == 1) q->count = 2; c->step = (c->size + NB_CAM_AT - 1) / NB_CAM_AT * NB_CAM_AT; long r = q->count ? SC(__NR_ftruncate, fd, NB_CAM_AT + (long)c->step * q->count) : 0; if (r) return r;
        c->count = q->count; for (int i = 0; i < NB_CAM_BUFS; i++) c->b[i].state = NB_MINE; return 0; }
    case VIDIOC_QUERYBUF: { struct v4l2_buffer *b = arg; if (b->type != V4L2_BUF_TYPE_VIDEO_CAPTURE || b->index >= c->count) return -EINVAL; show(c, b, b->index); return 0; }
    case VIDIOC_QBUF: { struct v4l2_buffer *b = arg; if (b->type != V4L2_BUF_TYPE_VIDEO_CAPTURE || b->index >= c->count || b->memory != V4L2_MEMORY_MMAP || c->b[b->index].state != NB_MINE) return -EINVAL;
        u32 i = b->index; c->b[i].order = c->order++; c->beat = now_us() / 1000; __sync_synchronize(); c->b[i].state = NB_QUEUED; show(c, b, i); return 0; }
    case VIDIOC_DQBUF: return dequeue(c, arg, fd, mask);
    case VIDIOC_STREAMON: if (*(u32 *)arg != V4L2_BUF_TYPE_VIDEO_CAPTURE || !c->count) return -EINVAL; if (c->streaming) return 0; c->pictures = 0; c->beat = now_us() / 1000; c->gen++; c->streaming = 1; __sync_synchronize(); attach(c, fd); return 0;
    case VIDIOC_STREAMOFF: c->streaming = 0; c->gen++; __sync_synchronize(); for (int i = 0; i < NB_CAM_BUFS; i++) c->b[i].state = NB_MINE; return 0;
    case VIDIOC_QUERYCTRL: case VIDIOC_QUERY_EXT_CTRL: case VIDIOC_G_CTRL: case VIDIOC_S_CTRL: return -EINVAL;
    }
    return -ENOTTY;
}
long camera_ioctl(int fd, u32 cmd, void *arg, u64 mask) {
    u64 magic = 0; if (SC(__NR_pread64, fd, &magic, 8, 0) != 8 || magic != NB_CAM_MAGIC) return SC(__NR_ioctl, fd, cmd, arg);
    struct nb_camera *c = (void *)SC(__NR_mmap, 0, NB_CAM_AT, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0); if ((long)c < 0 && (long)c > -4096) return (long)c;
    long r = answer(c, fd, cmd, arg, mask); SC(__NR_munmap, c, NB_CAM_AT); return r;
}
