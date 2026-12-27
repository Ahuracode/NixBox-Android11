#!/bin/bash
# Builds Mesa for the phone: Turnip on Qualcomm's own kernel driver (KGSL), and OpenGL on top of it with zink.
# The package of Arch has no KGSL, and needs LLVM (164 MB) for drivers that no phone has.
set -euo pipefail
W=${NIX_WORK:-$HOME/nixbox-work}; mkdir -p "$W/out/mesa" "$W/build/mesa"
# With KGSL alone Mesa leaves out libdrm, and with it GLX and shared pictures for X11. Keep them; the GPU that X hands out is ours.
sed -i '/This has to be below the freedreno_kmds check/,$!s/^    system_has_kms_drm = false$/    system_has_kms_drm = true/' "$W/dl/mesa/meson.build"
sed -i 's/^   return wsi_common_drm_devices_equal(fd, pdevice->local_fd);/   return pdevice->local_fd >= 0 || wsi_common_drm_devices_equal(fd, pdevice->local_fd);/' "$W/dl/mesa/src/freedreno/vulkan/tu_wsi.cc"
docker run --rm --platform linux/arm64 -v "$W/dl/mesa:/src:ro" -v "$W/build/mesa:/b" -v "$W/out/mesa:/out" -v "$W/pkgcache:/var/cache/pacman/pkg" nixbox-builder bash -ec '
  pacman -Sy --needed --noconfirm libglvnd libx11 libxcb xcb-util-keysyms libdrm >/dev/null
  [ -e /b/build.ninja ] || meson setup /b /src --prefix=/usr --libdir=lib --buildtype=release -Db_lto=false -Db_ndebug=true \
    -Dplatforms=x11 -Dgallium-drivers=zink -Dvulkan-drivers=freedreno -Dfreedreno-kmds=kgsl -Dllvm=disabled -Dglvnd=enabled \
    -Dglx=dri -Degl=enabled -Dgbm=disabled -Dopengl=true -Dgles1=disabled -Dgles2=enabled -Dvideo-codecs= -Dgallium-va=disabled -Dbuild-tests=false -Dtools= -Dvulkan-layers=
  ninja -C /b -j$(nproc); rm -rf /out/*; DESTDIR=/out ninja -C /b install >/dev/null
  rm -rf /out/usr/include /out/usr/lib/pkgconfig; find /out -name "*.so*" -type f -exec strip --strip-unneeded {} +
  mkdir -p /out/usr/lib/nixbox; touch /out/usr/lib/nixbox/mesa-ours'
du -sh "$W/out/mesa"; find "$W/out/mesa" -type f -size +100k -o -name '*icd*' | sed "s|$W/out/mesa||"
