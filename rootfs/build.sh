#!/bin/bash
# Installs the packages of the root file system with pacman, in an ARM64 container.
# Usage: build.sh  (result: $NIX_WORK/rootfs, owned by root)
set -euo pipefail
HERE=$(cd "$(dirname "$0")" && pwd); W=${NIX_WORK:-$HOME/nixbox-work}
docker image inspect nixbox-arch >/dev/null 2>&1 || docker import --platform linux/arm64 "$W/dl/alarm.tar.gz" nixbox-arch >/dev/null
mkdir -p "$W/pkgcache"
sudo mkdir -p "$W/rootfs"
docker run --rm --platform linux/arm64 --privileged -v "$W/rootfs:/new" -v "$W/pkgcache:/new/var/cache/pacman/pkg" -v "$HERE:/in:ro" nixbox-arch bash -ec '
  sed -i "s/^#\?DisableSandbox.*//; s/^\[options\]/[options]\nDisableSandbox\nParallelDownloads = 8/; s/^CheckSpace/#CheckSpace/" /etc/pacman.conf
  pacman-key --init >/dev/null 2>&1; pacman-key --populate archlinuxarm >/dev/null 2>&1
  mkdir -p /new/var/lib/pacman /new/etc /new/dev /new/proc /new/sys /new/run /new/tmp
  mount --bind /dev /new/dev; mount -t proc proc /new/proc
  cp /etc/resolv.conf /new/etc/resolv.conf 2>/dev/null || true
  pacman -r /new --config /etc/pacman.conf --cachedir /new/var/cache/pacman/pkg --noconfirm --needed -Sy $(grep -v "^#" /in/packages.txt)
  umount /new/dev /new/proc'
echo "rootfs: $(sudo du -sh --exclude=var/cache "$W/rootfs" | cut -f1)"
