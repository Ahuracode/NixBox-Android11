// One clipboard for Linux and the phone: the X half; the other is app/src/org/nixbox/Clip.java. What a program copies is written to from-linux,
// what comes in from-android is offered to the programs. A file is the type, a new line, and the data; the reader removes it.
#define _GNU_SOURCE
#include <X11/Xlib.h>
#include <X11/Xatom.h>
#include <X11/extensions/Xfixes.h>
#include <fcntl.h>
#include <poll.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/inotify.h>
#include <sys/stat.h>
#include <time.h>
#include <unistd.h>
#define DIR "/run/nixbox/clipboard/"
enum { MOST = 64 << 20, PIECE = 256 << 10 };
static Display *D; static Window W; static Atom CLIP, TARGETS, INCR, UTF8, TEXT, PLAIN, PLAIN8, STAMP, PROP, PNG;
static const char *const kinds[] = { "image/png", "image/jpeg", "image/webp", "image/gif", "image/bmp" }; enum { KINDS = 5 }; static Atom kind[KINDS];
static unsigned long last;      // of what both sides have already, so that nothing goes back and forth
static unsigned long sum(const char *t, const unsigned char *p, size_t n) { unsigned long h = 14695981039346656037UL; for (; *t; t++) h = (h ^ *t) * 1099511628211UL; while (n--) h = (h ^ *p++) * 1099511628211UL; return h; }

// ---- From a program to the phone ----
static Atom asked; static unsigned char *in; static size_t have; static int parts;
static void forget(void) { free(in); in = 0; have = 0; parts = 0; asked = None; }
static void ask(Atom a, Time t) { forget(); asked = a; XDeleteProperty(D, W, PROP); XConvertSelection(D, CLIP, a, PROP, W, t); }
static void deliver(void) {
    const char *type = "text/plain"; for (int i = 0; i < KINDS; i++) if (asked == kind[i]) type = kinds[i];
    if (asked == XA_STRING) { unsigned char *u = malloc(have * 2 + 1); size_t n = 0; for (size_t i = 0; i < have; i++) if (in[i] < 128) u[n++] = in[i]; else { u[n++] = 0xc0 | in[i] >> 6; u[n++] = 0x80 | (in[i] & 63); } free(in); in = u; have = n; }
    unsigned long h = sum(type, in, have);
    if (have && h != last) {
        FILE *f = fopen(DIR "linux.part", "w"); if (f) { fchmod(fileno(f), 0600); fprintf(f, "%s\n", type); fwrite(in, 1, have, f); if (!fclose(f) && !rename(DIR "linux.part", DIR "from-linux")) last = h; }
    }
    forget();
}
static int piece(Atom *type) {      // adds what is in the property; the number of bytes, or -1
    unsigned char *p = 0; int form; unsigned long n, more; if (XGetWindowProperty(D, W, PROP, 0, MOST / 4, True, AnyPropertyType, type, &form, &n, &more, &p) || !p) return -1;
    size_t len = n * (form == 32 ? sizeof(long) : form / 8); if (*type == INCR) len = 0;
    if (have + len > MOST || more) { XFree(p); forget(); return -1; }
    in = realloc(in, have + len + 1); memcpy(in + have, p, len); have += len; XFree(p); return len;
}
static void answered(XSelectionEvent *e) {
    if (!asked || e->target != asked || e->property == None) return; Atom t; int n = piece(&t); if (n < 0) return;
    if (t == INCR) { parts = 1; return; }
    if (asked != TARGETS) { deliver(); return; }
    Atom *a = (Atom *)in, best = None; int c = have / sizeof(Atom), rank = 99; const Atom want[] = { UTF8, PLAIN8, XA_STRING, kind[0], kind[1], kind[2], kind[3], kind[4] };
    for (int i = 0; i < c; i++) for (int k = 0; k < 8; k++) if (a[i] == want[k] && k < rank) rank = k, best = a[i];
    if (best) ask(best, e->time); else forget();
}

// ---- From the phone to programs ----
static unsigned char *out; static size_t size; static int picture; static Time since;
static struct send { Window w; Atom prop, type; unsigned char *p; size_t n, at; time_t began; } sends[16];     // large ones go in pieces
static void end(struct send *s) { free(s->p); if (s->w != W) XSelectInput(D, s->w, 0); memset(s, 0, sizeof *s); }
static void request(XSelectionRequestEvent *q) {
    XSelectionEvent r = { .type = SelectionNotify, .display = D, .requestor = q->requestor, .selection = q->selection, .target = q->target, .time = q->time, .property = q->property ? q->property : q->target };
    int text = q->target == UTF8 || q->target == PLAIN || q->target == PLAIN8 || q->target == TEXT || q->target == XA_STRING;
    if (!out) r.property = None;
    else if (q->target == TARGETS) { Atom a[] = { TARGETS, STAMP, UTF8, PLAIN8, PLAIN, TEXT, XA_STRING }, b[] = { TARGETS, STAMP, PNG }; XChangeProperty(D, r.requestor, r.property, XA_ATOM, 32, PropModeReplace, (void *)(picture ? b : a), picture ? 3 : 7); }
    else if (q->target == STAMP) XChangeProperty(D, r.requestor, r.property, XA_INTEGER, 32, PropModeReplace, (void *)&since, 1);
    else if (picture ? q->target != PNG : !text) r.property = None;
    else {
        Atom t = q->target == TEXT ? UTF8 : q->target;
        if (size <= PIECE) XChangeProperty(D, r.requestor, r.property, t, 8, PropModeReplace, out, size);
        else {
            struct send *s = 0; for (int i = 0; i < 16; i++) { if (sends[i].w && time(0) - sends[i].began > 60) end(&sends[i]); if (!sends[i].w) s = &sends[i]; }
            if (!s || !(s->p = malloc(size))) r.property = None;
            else { long n = size; memcpy(s->p, out, size); s->w = r.requestor; s->prop = r.property; s->type = t; s->n = size; s->at = 0; s->began = time(0); XSelectInput(D, s->w, PropertyChangeMask); XChangeProperty(D, s->w, s->prop, INCR, 32, PropModeReplace, (void *)&n, 1); }
        }
    }
    XSendEvent(D, r.requestor, False, 0, (XEvent *)&r);
}
static void more(XPropertyEvent *e) {
    for (int i = 0; i < 16; i++) { struct send *s = &sends[i]; if (!s->w || s->w != e->window || s->prop != e->atom) continue;
        size_t n = s->n - s->at < PIECE ? s->n - s->at : PIECE; XChangeProperty(D, s->w, s->prop, s->type, 8, PropModeReplace, s->p + s->at, n); s->at += n; s->began = time(0); if (!n) end(s); return; }
}
static void offer(void) {
    int f = open(DIR "from-android", O_RDONLY | O_CLOEXEC); if (f < 0) return; unlink(DIR "from-android"); struct stat st; fstat(f, &st); unsigned char *b = malloc(st.st_size + 1); size_t n = 0; ssize_t k;
    while (n < (size_t)st.st_size && (k = read(f, b + n, st.st_size - n)) > 0) n += k; close(f); unsigned char *e = memchr(b, '\n', n); if (!e) { free(b); return; }
    *e++ = 0; n -= e - b; unsigned long h = sum((char *)b, e, n); if (h == last) { free(b); return; } last = h; picture = !strncmp((char *)b, "image/", 6); free(out); out = malloc(n + 1); memcpy(out, e, n); size = n; free(b);
    // a time from the server, as the rules of X want
    XEvent v; XChangeProperty(D, W, STAMP, XA_STRING, 8, PropModeAppend, (void *)"", 0); XSync(D, False); while (!XCheckTypedWindowEvent(D, W, PropertyNotify, &v)) XSync(D, False); since = v.xproperty.time;
    forget(); XSetSelectionOwner(D, CLIP, W, since);
}
static int ignore(Display *d, XErrorEvent *e) { return 0; }     // windows go away while we talk to them

int main(void) {
    if (!(D = XOpenDisplay(0))) return 1; XSetErrorHandler(ignore); W = XCreateSimpleWindow(D, DefaultRootWindow(D), 0, 0, 1, 1, 0, 0, 0); XSelectInput(D, W, PropertyChangeMask);
#define A(n) XInternAtom(D, n, False)
    CLIP = A("CLIPBOARD"); TARGETS = A("TARGETS"); INCR = A("INCR"); UTF8 = A("UTF8_STRING"); TEXT = A("TEXT"); PLAIN = A("text/plain"); PLAIN8 = A("text/plain;charset=utf-8"); STAMP = A("TIMESTAMP"); PROP = A("NIXBOX_CLIP");
    for (int i = 0; i < KINDS; i++) kind[i] = A(kinds[i]); PNG = kind[0];
    int fix, err; if (!XFixesQueryExtension(D, &fix, &err)) return 1; XFixesSelectSelectionInput(D, W, CLIP, XFixesSetSelectionOwnerNotifyMask);
    mkdir(DIR, 0700); int n = inotify_init1(IN_CLOEXEC | IN_NONBLOCK); inotify_add_watch(n, DIR, IN_MOVED_TO); offer(); XFlush(D);
    struct pollfd p[2] = { { ConnectionNumber(D), POLLIN }, { n, POLLIN } };
    for (;;) {
        while (XPending(D)) {
            XEvent e; XNextEvent(D, &e);
            if (e.type == fix + XFixesSelectionNotify) { XFixesSelectionNotifyEvent *s = (void *)&e; if (s->owner != None && s->owner != W) ask(TARGETS, s->selection_timestamp); }
            else if (e.type == SelectionNotify) answered(&e.xselection);
            else if (e.type == SelectionRequest) request(&e.xselectionrequest);
            else if (e.type == SelectionClear) { free(out); out = 0; }
            else if (e.type == PropertyNotify) {
                if (e.xproperty.window != W) { if (e.xproperty.state == PropertyDelete) more(&e.xproperty); }
                else if (parts && e.xproperty.atom == PROP && e.xproperty.state == PropertyNewValue) { Atom t; int k = piece(&t); if (!k && have) deliver(); else if (k < 0) forget(); }
            }
        }
        XFlush(D); if (poll(p, 2, -1) < 0) continue; if (p[0].revents & (POLLHUP | POLLERR)) return 0;
        if (p[1].revents) { char b[1024]; while (read(n, b, sizeof b) > 0); offer(); XFlush(D); }
    }
}
