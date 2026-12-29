// unpack ARCHIVE ROOT ("-" reads standard input): puts a .tar.zst file system into ROOT, printing the percentage done. Absolute links get ROOT in
// front, as the core keeps them; those into the phone's own /proc, /sys, /dev and /storage stay.
#include "sys.h"
void *memcpy(void *d, const void *s, size_t n) { char *a = d; const char *b = s; while (n >= 16) { __builtin_memcpy_inline(a, b, 16); a += 16; b += 16; n -= 16; } while (n--) *a++ = *b++; return d; }
void *memmove(void *d, const void *s, size_t n) { char *a = d; const char *b = s; if (a <= b || a >= b + n) return memcpy(d, s, n); while (n--) a[n] = b[n]; return d; }
void *memset(void *d, int c, size_t n) { volatile char *a = d; while (n--) *a++ = c; return d; }
int memcmp(const void *x, const void *y, size_t n) { const u8 *a = x, *b = y; for (; n--; a++, b++) if (*a != *b) return *a - *b; return 0; }
size_t strlen(const char *s) { const char *p = s; while (*p) p++; return p - s; }
static void *zalloc(void *o, size_t n) { long p = SC(__NR_mmap, 0, n, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0); return p < 0 && p > -4096 ? 0 : (void *)p; }
static void zfree(void *o, void *p) {}
#define ZSTD_STATIC_LINKING_ONLY
#include ZSTD
#define IN (1 << 20)
#define OUT (4 << 20)
static u8 in[IN], out[OUT]; static size_t pos, have; static int src; static u64 done, total; static long shown = -1; static int ended;
static ZSTD_DStream *z; static ZSTD_inBuffer ib = { in, 0, 0 }; static const char *root;
static void fail(const char *a, const char *b, long e) {
    char m[1600], *p = put(m, "unpack: "); p = put(p, a); *p++ = ' '; for (int i = 0; i < 1000 && b[i]; i++) *p++ = b[i];
    p = put(p, " error "); p = putnum(p, e < 0 ? -e : e); *p++ = '\n'; SC(__NR_write, 2, m, p - m); SC(__NR_exit_group, 1); __builtin_unreachable();
}
static int fill(void) {      // the next part of the tar stream; 0 at its end
    ZSTD_outBuffer o = { out, OUT, 0 };
    while (!o.pos) {
        if (ib.pos == ib.size) {
            long n = SC(__NR_read, src, in, IN); if (n < 0) fail("reading", "the archive", n); if (!n) return 0;
            ib.size = n; ib.pos = 0; done += n; 
            long c = src ? (long)(done * 100 / total) : -1; if (src && c != shown) { char m[24], *p = putnum(m, shown = c); *p++ = '\n'; SC(__NR_write, 1, m, p - m); }
        }
        size_t r = ZSTD_decompressStream(z, &o, &ib); if (ZSTD_isError(r)) fail("bad data:", ZSTD_getErrorName(r), 0); ended = !r;
    }
    pos = 0; have = o.pos; return 1;
}
static int take(void *d, u64 n) { u8 *p = d; while (n) { if (pos == have && !fill()) return 0; size_t c = have - pos < n ? have - pos : n; if (p) { memcpy(p, out + pos, c); p += c; } pos += c; n -= c; } return 1; }
static u64 num(const char *s, int n) { u64 v = 0; if (*s & 0x80) { for (int i = 1; i < n; i++) v = v << 8 | (u8)s[i]; return v; } while (n && *s == ' ') s++, n--; while (n-- && *s >= '0' && *s <= '7') v = v * 8 + *s++ - '0'; return v; }
static char name[8192], link[8192], full[8192], to[8192], ext[65536];
// copies a name into one of the buffers above, or ends with an error when it does not fit
static void put_name(char *to_, const char *from, const char *what) { if (strlen(from) >= sizeof name) fail("name too long:", what, 0); put(to_, from); }
static void parents(char *p) { for (char *s = p + strlen(root) + 1; *s; s++) if (*s == '/') { *s = 0; SC(__NR_mkdirat, AT_FDCWD, p, 0755); *s = '/'; } }
static void copy(const char *from, const char *dst, u32 mode) {
    long a = SC(__NR_openat, AT_FDCWD, from, O_RDONLY), b, n; if (a < 0) fail("hard link to", from, a);
    if ((b = SC(__NR_openat, AT_FDCWD, dst, O_WRONLY | O_CREAT | O_TRUNC, 0600)) < 0) fail("creating", dst, b);
    static char buf[1 << 16]; while ((n = SC(__NR_read, a, buf, sizeof buf)) > 0) if (SC(__NR_write, b, buf, n) != n) fail("writing", dst, 28);
    struct stat st; if (!SC(__NR_fstat, a, &st)) SC(__NR_fchmod, b, st.st_mode & 07777); SC(__NR_close, a); SC(__NR_close, b);
}
void start_c(long *sp) {
    if (sp[0] != 3) fail("usage:", "unpack ARCHIVE ROOT", 0);
    src = streq((char *)sp[2], "-") ? 0 : SC(__NR_openat, AT_FDCWD, sp[2], O_RDONLY); if (src < 0) fail("opening", (char *)sp[2], src);
    struct stat st; long sr = SC(__NR_fstat, src, &st); if (sr) fail("reading", (char *)sp[2], sr); total = st.st_size ? st.st_size : 1; root = (char *)sp[3]; SC(__NR_mkdirat, AT_FDCWD, root, 0755);
    z = ZSTD_createDStream_advanced((ZSTD_customMem){ zalloc, zfree, 0 }); if (!z) fail("out of", "memory", 0);
    char h[512]; int longname = 0, longlink = 0;
    while (take(h, 512) && h[0]) {
        u64 size = num(h + 124, 12); u32 mode = num(h + 100, 8) & 07777; char t = h[156];
        if (t == 'L' || t == 'K' || t == 'x' || t == 'g') {
            if (size >= sizeof ext) fail("header too long after", name, 0);
            take(ext, size); ext[size] = 0; take(0, -size & 511);
            if (t == 'L') { put_name(name, ext, "a long name"); longname = 1; } else if (t == 'K') { put_name(link, ext, "a long link"); longlink = 1; }
            else if (t == 'x') for (char *p = ext, *end = ext + size; p < end && *p;) {      // records "LENGTH key=value\n"; LENGTH counts the whole record
                const char *s = p; u64 n = getnum(&s); if (!n || n > (u64)(end - p) || *s != ' ' || s + 1 >= p + n) fail("bad pax header after", name, 0);
                p[n - 1] = 0; const char *v; s++;
                if ((v = after(s, "path="))) { put_name(name, v, "a pax path"); longname = 1; } else if ((v = after(s, "linkpath="))) { put_name(link, v, "a pax link"); longlink = 1; } p += n;
            }
            continue;
        }
        if (!longname) { char *p = name; if (h[345] && !memcmp(h + 257, "ustar\0", 6)) { for (int i = 0; i < 155 && h[345 + i]; i++) *p++ = h[345 + i]; *p++ = '/'; } for (int i = 0; i < 100 && h[i]; i++) *p++ = h[i]; *p = 0; }
        if (!longlink) { int i = 0; for (; i < 100 && h[157 + i]; i++) link[i] = h[157 + i]; link[i] = 0; }
        longname = longlink = 0;
        const char *n = name; if (n[0] == '.' && n[1] == '/') n += 2; while (*n == '/') n++; if (!*n || streq(n, ".")) { take(0, (size + 511) & ~511ul); continue; }
        for (const char *p = n; *p; p++) if (p[0] == '.' && p[1] == '.' && (p == n || p[-1] == '/') && (!p[2] || p[2] == '/')) fail("unsafe name", n, 0);
        if (strlen(root) + strlen(n) + 2 > sizeof full) fail("path too long:", n, 0);
        char *e = put(put(put(full, root), "/"), n); if (e[-1] == '/') e[-1] = 0;
        long r = 0;
        if (t == '5') { r = SC(__NR_mkdirat, AT_FDCWD, full, 0755); if (r == -ENOENT) { parents(full); r = SC(__NR_mkdirat, AT_FDCWD, full, 0755); } if (r == -EEXIST) r = 0; if (!r) SC(__NR_fchmodat, AT_FDCWD, full, mode | 0700); }
        else if (t == '2' || t == '1') {
            const char *l = link; int host = inside(l, "/proc") || inside(l, "/sys") || (inside(l, "/dev") && !inside(l, "/dev/shm")) || inside(l, "/storage");
            if (strlen(root) + strlen(l) + 2 > sizeof to) fail("link too long:", l, 0);
            if (t == '1') { if (l[0] == '.' && l[1] == '/') l += 2; put(put(put(to, root), "/"), l); }
            else put(*l == '/' && !host ? put(to, root) : to, l);
            SC(__NR_unlinkat, AT_FDCWD, full, 0); parents(full);
            if (t == '1') copy(to, full, mode); else r = SC(__NR_symlinkat, to, AT_FDCWD, full);
        } else if (t == '0' || t == 0) {
            SC(__NR_unlinkat, AT_FDCWD, full, 0); int o = O_WRONLY | O_CREAT | O_EXCL; long f = SC(__NR_openat, AT_FDCWD, full, o, 0600);
            if (f == -ENOENT) { parents(full); f = SC(__NR_openat, AT_FDCWD, full, o, 0600); } if (f < 0) fail("creating", full, f);
            for (u64 left = size; left;) { if (pos == have && !fill()) fail("archive ends in", n, 0); size_t c = have - pos < left ? have - pos : left; long w = SC(__NR_write, f, out + pos, c); if (w <= 0) fail("writing", full, w); pos += w; left -= w; }
            SC(__NR_fchmod, f, mode | 0600); struct __kernel_timespec tm[2] = { { num(h + 136, 12), 0 }, { num(h + 136, 12), 0 } }; SC(__NR_utimensat, f, 0, tm, 0); SC(__NR_close, f);
            take(0, -size & 511); continue;
        }
        if (r < 0) fail("creating", full, r);
        take(0, (size + 511) & ~511ul);
    }
    while (fill());
    if (src ? shown != 100 : !ended) fail("archive ends early after", name, 0);
    SC(__NR_exit_group, 0);
}
asm(".globl _start\n_start: mov x0, sp\n and sp, x0, #-16\n b start_c\n");
