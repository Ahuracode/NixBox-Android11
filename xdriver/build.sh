#!/bin/bash
# Builds the X driver with clang against the headers of the ARM64 builder image: nothing of ARM64 has to run here.
set -euo pipefail
cd "$(dirname "$0")"; W=${NIX_WORK:-$HOME/nixbox-work}; S=$W/build/sysroot; D=$W/out/xdriver/usr/lib/xorg/modules/drivers; mkdir -p "$D"
if [ ! -e "$S/usr/lib/libc.so.6" ]; then
    mkdir -p "$S/usr/lib"; id=$(docker create --platform linux/arm64 nixbox-builder true)
    docker cp -q "$id:/usr/include" "$S/usr/"; docker cp -q "$id:/usr/lib/pkgconfig" "$S/usr/lib/"; docker cp -q "$id:/usr/share/pkgconfig" "$S/usr/lib/pkgconfig-share"; docker cp -q -L "$id:/usr/lib/libc.so.6" "$S/usr/lib/"; docker rm "$id" >/dev/null
fi
F=$(PKG_CONFIG_SYSROOT_DIR=$S PKG_CONFIG_LIBDIR=$S/usr/lib/pkgconfig:$S/usr/lib/pkgconfig-share pkg-config --cflags xorg-server)
clang-15 --target=aarch64-linux-gnu --sysroot="$S" -isystem "$S/usr/include" -fuse-ld=lld -O2 -fPIC -shared -s -nostdlib -Wall -Wno-unused-variable -Wno-misleading-indentation -Wno-empty-body $F -o nixbox_drv.so.new nixbox_drv.c "$S/usr/lib/libc.so.6"
mv -f nixbox_drv.so.new "$D/nixbox_drv.so"; ls -l "$D/nixbox_drv.so"
