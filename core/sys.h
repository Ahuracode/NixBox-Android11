// The bare minimum a program without a C library needs: raw system calls, strings, kernel types.
#pragma once
#include <stddef.h>
#include <stdint.h>
#include <asm/unistd.h>
#include <linux/errno.h>
#include <linux/fcntl.h>
#include <linux/stat.h>
#include <asm-generic/stat.h>
#define AF_UNIX 1
#include <linux/time_types.h>
#include <linux/elf.h>
#include <linux/auxvec.h>
#include <linux/mman.h>
#include <linux/prctl.h>
#include <linux/seccomp.h>
#include <linux/filter.h>
#include <linux/audit.h>
#include <linux/futex.h>
#include <linux/un.h>
#include <linux/uio.h>
typedef uint8_t u8; typedef uint16_t u16; typedef uint32_t u32; typedef uint64_t u64; typedef int64_t s64;

static inline long sc6(long n, long a, long b, long c, long d, long e, long f) {
    register long x8 asm("x8") = n, x0 asm("x0") = a, x1 asm("x1") = b, x2 asm("x2") = c, x3 asm("x3") = d, x4 asm("x4") = e, x5 asm("x5") = f;
    asm volatile("svc #0" : "+r"(x0) : "r"(x8), "r"(x1), "r"(x2), "r"(x3), "r"(x4), "r"(x5) : "memory", "cc");
    return x0;
}
#define SC_N(_1,_2,_3,_4,_5,_6,_7,N,...) N
#define L(x) ((long)(x))
#define sc1(n) sc6(n,0,0,0,0,0,0)
#define sc2(n,a) sc6(n,L(a),0,0,0,0,0)
#define sc3(n,a,b) sc6(n,L(a),L(b),0,0,0,0)
#define sc4(n,a,b,c) sc6(n,L(a),L(b),L(c),0,0,0)
#define sc5(n,a,b,c,d) sc6(n,L(a),L(b),L(c),L(d),0,0)
#define sc6_(n,a,b,c,d,e) sc6(n,L(a),L(b),L(c),L(d),L(e),0)
#define sc7_(n,a,b,c,d,e,f) sc6(n,L(a),L(b),L(c),L(d),L(e),L(f))
#define SC(...) SC_N(__VA_ARGS__,sc7_,sc6_,sc5,sc4,sc3,sc2,sc1)(__VA_ARGS__)

void *memcpy(void *, const void *, size_t);
void *memset(void *, int, size_t);
void *memmove(void *, const void *, size_t);
int memcmp(const void *, const void *, size_t);
size_t strlen(const char *);
static inline int streq(const char *a, const char *b) { while (*a && *a == *b) a++, b++; return *a == *b; }
// s begins with prefix p: the rest, or null
static inline const char *after(const char *s, const char *p) { while (*p) if (*s++ != *p++) return 0; return s; }
// the path s is p or inside it: the rest ("" or "/..."), or null
static inline const char *inside(const char *s, const char *p) { const char *r = after(s, p); return r && (*r == 0 || *r == '/') ? r : 0; }
static inline char *put(char *d, const char *s) { while (*s) *d++ = *s++; *d = 0; return d; }
static inline char *putnum(char *d, u64 v) { char b[24]; int n = 0; do b[n++] = '0' + v % 10; while (v /= 10); while (n) *d++ = b[--n]; *d = 0; return d; }
static inline u64 getnum(const char **s) { u64 v = 0; while (**s >= '0' && **s <= '9') v = v * 10 + (*(*s)++ - '0'); return v; }
