#!/bin/bash
# Brings an installed root in line with packages.txt: adds what is listed, removes what nothing needs any more.
set -euo pipefail
HERE=$(cd "$(dirname "$0")" && pwd); W=${NIX_WORK:-$HOME/nixbox-work}
docker run --rm --platform linux/arm64 --privileged -v "$W/rootfs:/new" -v "$W/pkgcache:/new/var/cache/pacman/pkg" -v "$HERE:/in:ro" nixbox-arch bash -ec '
  sed -i "s/^#\?DisableSandbox.*//; s/^\[options\]/[options]\nDisableSandbox\nParallelDownloads = 8/; s/^CheckSpace/#CheckSpace/" /etc/pacman.conf
  pacman-key --init >/dev/null 2>&1; pacman-key --populate archlinuxarm >/dev/null 2>&1
  P="pacman -r /new --config /etc/pacman.conf --cachedir /new/var/cache/pacman/pkg --noconfirm"
  mount --bind /dev /new/dev; mount -t proc proc /new/proc
  want=$(grep -v "^#" /in/packages.txt | tr " " "\n" | grep .)
  $P -S --needed $want
  $P -D --asdeps $($P -Qqe) >/dev/null; $P -D --asexplicit $want >/dev/null
  while o=$($P -Qqdtt) && [ -n "$o" ]; do $P -Rns $o; done
  umount /new/dev /new/proc'
