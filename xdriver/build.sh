#!/bin/bash
# Builds the X driver in the ARM64 builder.
set -euo pipefail
cd "$(dirname "$0")"; W=${NIX_WORK:-$HOME/nixbox-work}; D=$W/out/xdriver/usr/lib/xorg/modules/drivers; mkdir -p "$D"
docker run --rm --platform linux/arm64 -v "$PWD:/x:ro" -v "$W/out/xdriver:/out" nixbox-builder bash -ec 'gcc -O2 -fPIC -shared -s -Wall -Wno-unused-variable -Wno-misleading-indentation $(pkg-config --cflags xorg-server) -o /out/usr/lib/xorg/modules/drivers/nixbox_drv.so /x/nixbox_drv.c'
ls -l "$D/nixbox_drv.so"
