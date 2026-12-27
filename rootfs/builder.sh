#!/bin/bash
# Makes the container image nixbox-builder: ARM64 Arch with what Turnip and the X driver need to build.
set -euo pipefail
W=${NIX_WORK:-$HOME/nixbox-work}
docker image inspect nixbox-arch >/dev/null 2>&1 || docker import --platform linux/arm64 "$W/dl/alarm.tar.gz" nixbox-arch >/dev/null
docker rm -f nixbox-builder-tmp >/dev/null 2>&1 || true
docker run --platform linux/arm64 --name nixbox-builder-tmp nixbox-arch bash -ec '
  sed -i "s/^#\?DisableSandbox.*//; s/^\[options\]/[options]\nDisableSandbox\nParallelDownloads = 8/; s/^CheckSpace/#CheckSpace/; s/^#\?IgnorePkg.*/IgnorePkg = linux-aarch64 linux-firmware/" /etc/pacman.conf
  pacman-key --init >/dev/null 2>&1; pacman-key --populate archlinuxarm >/dev/null 2>&1
  pacman -Syu --noconfirm --needed base-devel meson ninja python-mako python-yaml python-packaging glslang bison flex xorg-server-devel xorgproto libx11 libxext libxfixes libxshmfence libxxf86vm libxrandr libdrm wayland wayland-protocols libdisplay-info zlib zstd expat libelf spirv-tools libpulse
  pacman -Scc --noconfirm >/dev/null'
docker commit nixbox-builder-tmp nixbox-builder >/dev/null; docker rm nixbox-builder-tmp >/dev/null
echo builder ready
