#!/bin/bash
# Does the pointer flicker? tests/pointer.sh [nixbox_drv.so] [seconds]: runs the image's Xorg with the driver under qemu in a container, and pointer.py as the app.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd); W=${NIX_WORK:-$HOME/nixbox-work}; drv=$(realpath "${1:-$W/out/xdriver/usr/lib/xorg/modules/drivers/nixbox_drv.so}"); I=${IMAGE:-$W/image-full}
docker image inspect nixbox-qemu >/dev/null 2>&1 || printf 'FROM debian:trixie\nRUN apt-get update -qq && apt-get install -y -qq --no-install-recommends qemu-user x11-xkb-utils xkb-data\n' | docker build -q -t nixbox-qemu - >/dev/null
T=$(mktemp -d); mkdir -m 777 "$T/x" "$T/m"; cp -r "$I/usr/lib/xorg/modules/." "$T/m/"; cp "$drv" "$T/m/drivers/nixbox_drv.so"
python3 "$here/pointer.py" "$T" "${2:-20}" & P=$!
for i in {1..50}; do [ -S "$T/display" ] && break; sleep .1; done
id=$(docker run -d -v "$I/usr:/img/usr:ro" -v "$T/m:/m:ro" -v "$T:/run/nixbox" -v "$T/x:/tmp/.X11-unix" -v "$here/../rootfs/files/etc/X11/nixbox.conf:/etc/X11/nixbox.conf:ro" nixbox-qemu \
    sh -c 'ln -s usr/lib /img/lib; exec qemu-aarch64 -L /img /img/usr/lib/Xorg :0 -config nixbox.conf -modulepath /m -seat nixbox -logfile /tmp/log -noreset -nolisten tcp -ac')
r=0; wait $P || r=$?; [ $r = 0 ] || { docker logs "$id" 2>&1 | tail -${LINES_:-3}; }; docker rm -f "$id" >/dev/null; rm -rf "$T" 2>/dev/null || true
[ $r = 0 ] && echo "PASS pointer" || echo "FAIL pointer"; exit $r
