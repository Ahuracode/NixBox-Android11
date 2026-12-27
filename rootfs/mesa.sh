#!/bin/bash
# Builds Mesa for the phone: Turnip on Qualcomm's own kernel driver (KGSL), and OpenGL on top of it with zink.
# The package of Arch has no KGSL, and needs LLVM (164 MB) for drivers that no phone has.
set -euo pipefail
W=${NIX_WORK:-$HOME/nixbox-work}; mkdir -p "$W/out/mesa" "$W/build/mesa"
# Changes a file only where there is something to change, or it would be compiled again each time.
edit() { sed -E "$1" "$2" | cmp -s - "$2" || sed -i -E "$1" "$2"; }
# With KGSL alone Mesa leaves out libdrm, and with it GLX and shared pictures for X11. Keep them; the GPU that X hands out is ours.
edit '/This has to be below the freedreno_kmds check/,$!s/^    system_has_kms_drm = false$/    system_has_kms_drm = true/' "$W/dl/mesa/meson.build"
edit 's/^   return wsi_common_drm_devices_equal\(fd, pdevice->local_fd\);/   return pdevice->local_fd >= 0 || wsi_common_drm_devices_equal(fd, pdevice->local_fd);/' "$W/dl/mesa/src/freedreno/vulkan/tu_wsi.cc"
# That also offers displays without X, which this driver refuses: then nothing that asks for all there is finds a GPU.
edit '/^ +\.(KHR_display|KHR_get_display_properties2|EXT_acquire_drm_display|EXT_direct_mode_display|EXT_display_surface_counter|EXT_display_control) += true,$/d' "$W/dl/mesa/src/freedreno/vulkan/tu_device.cc"
# EGL looks the GPU up among the DRM devices, where it is not; there is only this one.
edit 's/^   if \(screen->fd != -1\)$/   if (0)/' "$W/dl/mesa/src/gallium/frontends/dri/kopper.c"
edit 's/dri2_setup_device\(disp, disp->Options.ForceSoftware \|\| force_zink\)/dri2_setup_device(disp, disp->Options.ForceSoftware || disp->Options.Zink)/' "$W/dl/mesa/src/egl/drivers/dri2/platform_x11.c"
# Other drivers make X wait until a picture is drawn; KGSL does not, and X would show what was in it before (flicker). Wait before giving it to X.
edit '/^x11_needs_wait_for_fences\(const/,/^}/s/^   if \(wsi_conn->is_xwayland\) \{$/   if (1) return true;\n   if (wsi_conn->is_xwayland) {/' "$W/dl/mesa/src/vulkan/wsi/wsi_common_x11.c"
# KGSL has no semaphores that two devices can share. Chromium needs them for WebGPU, or it draws that on the CPU.
grep -q kgsl_shared_sync "$W/dl/mesa/src/freedreno/vulkan/tu_knl_kgsl.cc" || patch -d "$W/dl/mesa" -p1 < "$(dirname "$0")/mesa-semaphores.patch"
docker run --rm --platform linux/arm64 -v "$W/dl/mesa:/src:ro" -v "$W/build/mesa:/b" -v "$W/out/mesa:/out" -v "$W/pkgcache:/var/cache/pacman/pkg" nixbox-builder bash -ec '
  pacman -Sy --needed --noconfirm libglvnd libx11 libxcb xcb-util-keysyms libdrm >/dev/null
  [ -e /b/build.ninja ] || meson setup /b /src --prefix=/usr --libdir=lib --buildtype=release -Db_lto=false -Db_ndebug=true \
    -Dplatforms=x11 -Dgallium-drivers=zink -Dvulkan-drivers=freedreno -Dfreedreno-kmds=kgsl -Dllvm=disabled -Dglvnd=enabled \
    -Dglx=dri -Degl=enabled -Dgbm=disabled -Dopengl=true -Dgles1=disabled -Dgles2=enabled -Dvideo-codecs= -Dgallium-va=disabled -Dbuild-tests=false -Dtools= -Dvulkan-layers=
  ninja -C /b -j$(nproc); rm -rf /out/*; DESTDIR=/out ninja -C /b install >/dev/null
  rm -rf /out/usr/include /out/usr/lib/pkgconfig; find /out -name "*.so*" -type f -exec strip --strip-unneeded {} +
  mkdir -p /out/usr/lib/nixbox; touch /out/usr/lib/nixbox/mesa-ours'
du -sh "$W/out/mesa"; find "$W/out/mesa" -type f -size +100k -o -name '*icd*' | sed "s|$W/out/mesa||"
