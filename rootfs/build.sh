#!/bin/bash
# Installs the packages of the CLI root file system (rootfs/packages.txt) with Arch Linux ARM's own pacman.
# Runs on an ARM64 Linux host as root (or with sudo), in a plain chroot of the Arch Linux ARM base tarball: no Docker, no emulation.
# GitHub Actions: ubuntu-24.04-arm. Result: $NIX_WORK/rootfs (owned by root).
#   NIX_WORK   work folder (default ~/nixbox-work)
#   ALARM_URL  the Arch Linux ARM tarball used as the builder (only its pacman and keyring are used)
set -euo pipefail
HERE=$(cd "$(dirname "$0")" && pwd); W=${NIX_WORK:-$HOME/nixbox-work}
[ "$(uname -m)" = aarch64 ] || { echo "build.sh: needs an aarch64 host (e.g. GitHub's ubuntu-24.04-arm)" >&2; exit 1; }
S=; [ "$(id -u)" = 0 ] || S=sudo
B=$W/alarm R=$W/rootfs
URL=${ALARM_URL:-http://os.archlinuxarm.org/os/ArchLinuxARM-aarch64-latest.tar.gz}
mkdir -p "$W/dl" "$W/pkgcache"
if [ ! -x "$B/usr/bin/pacman" ]; then
    [ -s "$W/dl/alarm.tar.gz" ] || curl -fL --retry 3 -o "$W/dl/alarm.tar.gz" "$URL"
    $S mkdir -p "$B"
    # the kernel, its modules and firmware are not needed to run pacman
    $S tar -xzpf "$W/dl/alarm.tar.gz" -C "$B" --exclude='./boot/*' --exclude='./usr/lib/firmware/*' --exclude='./usr/lib/modules/*' 2>/dev/null
fi
$S rm -f "$B/etc/resolv.conf"; $S cp -L /etc/resolv.conf "$B/etc/resolv.conf"
$S mkdir -p "$R" "$B/new" "$B/in" "$B/cache"
cleanup() { for m in new cache dev proc; do $S umount -l "$B/$m" 2>/dev/null || true; done; }
trap cleanup EXIT
$S mount --bind /proc "$B/proc"; $S mount --bind /dev "$B/dev"; $S mount --bind "$R" "$B/new"; $S mount --bind "$W/pkgcache" "$B/cache"
$S cp "$HERE/packages.txt" "$HERE/stub.sh" "$B/in/"
$S chroot "$B" /bin/bash -ec '
  sed -i "s/^#\?DisableSandbox.*//; s/^\[options\]/[options]\nDisableSandbox\nParallelDownloads = 8/; s/^CheckSpace/#CheckSpace/" /etc/pacman.conf
  [ -e /etc/pacman.d/gnupg/trustdb.gpg ] || { pacman-key --init >/dev/null 2>&1; pacman-key --populate archlinuxarm >/dev/null 2>&1; }
  mkdir -p /new/var/lib/pacman /new/etc /new/dev /new/proc /new/sys /new/run /new/tmp
  rm -f /in/*.pkg.tar.zst; bash /in/stub.sh /in >/dev/null
  pacman -r /new --config /etc/pacman.conf --noconfirm -U /in/nixbox-cli-base-*.pkg.tar.zst >/dev/null
  pacman -r /new --config /etc/pacman.conf --cachedir /cache --noconfirm --needed -Sy $(grep -v "^#" /in/packages.txt)
  # what pulled in a service manager or graphics would be a mistake in packages.txt
  for p in systemd xorg-server wayland mesa libx11 fontconfig; do ! pacman -r /new -Qq | grep -qx $p || { echo "unwanted package in the base: $p" >&2; exit 1; }; done
  pacman -r /new -Q | wc -l | sed "s/^/packages: /"'
echo "rootfs: $($S du -sh --exclude=var/cache "$R" | cut -f1)"
