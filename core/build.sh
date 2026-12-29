#!/bin/bash
# Builds the native runtime: static ARM64 programs without a C library, run by the app from its native library folder.
#   libnixbox.so  the ELF loader and the seccomp system-call layer (loader.c trap.c sysv.c hardware.c)
#   libunpack.so  the zstd/tar unpacker of the root file system (unpack.c)
#   libnbpty.so   the pseudo-terminal relay of the terminal view (pty.c)
# norelro keeps variables and .bss in one segment. A .bss segment of its own that starts inside the page of .data makes kernels from 6.7 on
# clear that page: the unpacker of upstream 0.2.0 lost its variables there and ended with "Could not start: 18446744073709551615".
#   CC=clang (any clang >= 15 with lld), NIX_WORK=~/nixbox-work, BIONIC_UAPI=<AOSP bionic/libc/kernel> (fetched when missing), ZSTD_SRC=<zstd source>
set -euo pipefail
cd "$(dirname "$0")"; W=${NIX_WORK:-$HOME/nixbox-work}; CC=${CC:-clang}; mkdir -p "$W/out" "$W/dl"
U=${BIONIC_UAPI:-$W/dl/bionic-kernel}
if [ ! -d "$U/uapi" ]; then      # Android's own copy of the Linux UAPI headers (AOSP bionic, Apache-2.0 / GPL-2.0 WITH Linux-syscall-note)
    mkdir -p "$U"; curl -fsSL --retry 3 "https://android.googlesource.com/platform/bionic/+archive/${BIONIC_REF:-refs/heads/main}/libc/kernel.tar.gz" | tar xz -C "$U"
fi
Z=${ZSTD_SRC:-$W/dl/zstd}
if [ ! -e "$Z/build/single_file_libs/zstddeclib.c" ]; then
    [ -d "$Z/lib" ] || { rm -rf "$Z"; git clone -q --depth 1 --branch ${ZSTD_TAG:-v1.5.7} https://github.com/facebook/zstd "$Z"; }
    (cd "$Z/build/single_file_libs" && python3 combine.py -r ../../lib -x legacy/zstd_legacy.h -o zstddeclib.c zstddeclib-in.c)
fi
LD=lld; LLD=$($CC -print-prog-name=ld.lld); [ -x "$LLD" ] || command -v ld.lld >/dev/null || { echo "build.sh: needs lld" >&2; exit 1; }
# Tuned for the Helio P65 (2x Cortex-A75 + 6x Cortex-A55): instruction scheduling for the A55, which both clusters run well.
# The instruction set stays ARMv8.0: -mcpu=cortex-a55 lets clang put ARMv8.1+ instructions (LSE atomics) into the code, which
# end in SIGILL on Cortex-A53 phones (seen in tests/kernel414 on an ARMv8.0 CPU: "Illegal instruction"). NIX_CPU overrides.
CPU=${NIX_CPU:--march=armv8-a -mtune=cortex-a55}
C=($CC --target=aarch64-linux-gnu -O2 $CPU -mno-outline-atomics -ffreestanding -fno-stack-protector -fno-pic -fno-builtin-memcpy -fno-builtin-memset -Wall -Wno-misleading-indentation -Wno-bitwise-op-parentheses -Wno-unused-value -Wno-logical-op-parentheses -Wno-parentheses -Wno-dangling-else -Wno-empty-body \
  -fno-asynchronous-unwind-tables -nostdinc -isystem shim -isystem "$($CC -print-resource-dir)/include" -isystem "$U/uapi" -isystem "$U/uapi/asm-arm64" -isystem "$U/android/uapi" \
  -nostdlib -static -fuse-ld=$LD -Wl,-T,link.ld -Wl,-z,max-page-size=4096 -Wl,-z,norelro -Wl,--build-id=none -s)
mkdir -p shim/sys; printf '#pragma once\n#include <linux/time.h>\n' > shim/sys/time.h
printf '#pragma once\n#include <stddef.h>\nvoid *memcpy(void *, const void *, size_t); void *memmove(void *, const void *, size_t); void *memset(void *, int, size_t); int memcmp(const void *, const void *, size_t); size_t strlen(const char *);\n' > shim/string.h
printf '#pragma once\n#include <stddef.h>\nstatic inline void *malloc(size_t n) { return 0; } static inline void *calloc(size_t n, size_t m) { return 0; } static inline void free(void *p) {}\n' > shim/stdlib.h
"${C[@]}" -o "$W/out/libnixbox.so" loader.c trap.c sysv.c hardware.c &
"${C[@]}" -o "$W/out/libnbpty.so" pty.c &
"${C[@]}" -w -DZSTD_DISABLE_ASM -DZSTD="\"$Z/build/single_file_libs/zstddeclib.c\"" -o "$W/out/libunpack.so" unpack.c & wait
RE=$($CC -print-prog-name=llvm-readelf); command -v "$RE" >/dev/null || RE=llvm-readelf
for f in nixbox unpack nbpty; do [ "$($RE -lW "$W/out/lib$f.so" | grep -cE "LOAD.* RW ")" = 1 ] || { echo "lib$f.so: variables and .bss have to be in one segment"; exit 1; }; done
ls -l "$W/out/libnixbox.so" "$W/out/libunpack.so" "$W/out/libnbpty.so"
