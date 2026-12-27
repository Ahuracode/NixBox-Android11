#!/bin/bash
# Builds the core: one static ARM64 program without a C library.
set -euo pipefail
cd "$(dirname "$0")"; W=${NIX_WORK:-$HOME/nixbox-work}; U=${BIONIC_UAPI:-$HOME/droidbox-work/aosp/bionic/libc/kernel}
clang-15 --target=aarch64-linux-gnu -O2 -march=armv8-a -mno-outline-atomics -ffreestanding -fno-stack-protector -fno-pic -fno-builtin-memcpy -fno-builtin-memset -Wall -Wno-misleading-indentation -Wno-bitwise-op-parentheses -Wno-unused-value \
  -fno-asynchronous-unwind-tables -nostdinc -isystem shim -isystem "$(clang-15 -print-resource-dir)/include" -isystem "$U/uapi" -isystem "$U/uapi/asm-arm64" -isystem "$U/android/uapi" \
  -nostdlib -static -fuse-ld=lld-15 -Wl,-T,link.ld -Wl,-z,max-page-size=4096 -Wl,--build-id=none -s -o "$W/out/libnixbox.so" loader.c trap.c sysv.c
ls -l "$W/out/libnixbox.so"
