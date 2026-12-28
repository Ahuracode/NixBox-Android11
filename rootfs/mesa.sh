#!/bin/bash
# Builds Mesa for the phone with clang, on any host: Turnip on Qualcomm's own kernel driver (KGSL) with OpenGL on top (zink), VirGL for
# other GPUs, and softpipe for none. The package of Arch has no KGSL, and needs LLVM (164 MB) for drivers that no phone has.
# CC and CXX: a clang new enough for Mesa. What mesa.patch changes:
# - GLX, EGL and shared pictures for X11 without a DRM device; no display extensions, which this driver refuses
# - X waits until a picture is drawn; KGSL does not, and X would show what was in it before (flicker)
# - semaphores that two devices can share: Chromium needs them for WebGPU, or it draws that on the CPU
# - the GPU time of all programs, counted in /dev/shm/nixbox-gpu; Android does not tell an app the load of the GPU
# - VirGL waits for the pictures of Android's OpenGL
# - much less time to compile big shaders (agent/chromespawngpu.md)
# - pixel shaders of a7xx get 288 constants instead of 512, the size that vertex and pixel shader share: with all of them in one,
#   Turnip compiled each big pixel shader twice and took the second, longer one
# - TU_COMPILE_NICE=N gives worker threads a low priority while they compile a shader, TU_COMPILE_THREADS=N limits how many
#   compile at once. Both are off: no clear gain in speed, and no less load
# turnip.profdata tells clang 23 or newer which code of the shader compiler runs often (PGO): 10-15 % less time, the same shaders.
set -euo pipefail
HERE=$(cd "$(dirname "$0")" && pwd); W=${NIX_WORK:-$HOME/nixbox-work}; S=$W/build/mesa-sys; X=$W/build/mesa-cross; C=$W/build/cl23; V=26.3.3; M=$W/dl/mesa
[ -d "$M" ] || { git clone -q --depth 1 -b mesa-$V https://gitlab.freedesktop.org/mesa/mesa.git "$M"; git -C "$M" apply "$HERE/mesa.patch"; }
if [ ! -d "$S" ]; then   # headers and libraries of the packages, before finish.sh takes the headers out
    mkdir -p "$S/usr/share"; cp -a --reflink=auto "$W/rootfs/usr/"{include,lib} "$S/usr/" 2>/dev/null || true; ln -s usr/lib "$S/lib"; cp -a "$W/rootfs/usr/share/pkgconfig" "$S/usr/share/"
    tar -C "$S" --exclude='.*' -xJf "$W"/pkgcache/xorgproto-*.pkg.tar.xz
fi
mkdir -p "$C"; for n in "clang ${CC:-clang}" "clang++ ${CXX:-clang++}"; do set -- $n; [ -e "$C/aarch64-$1" ] || { printf '#!/bin/sh\nexec %s --target=aarch64-linux-gnu --sysroot=%s --start-no-unused-arguments -fuse-ld=lld --end-no-unused-arguments "$@"\n' "$2" "$S" > "$C/aarch64-$1"; chmod +x "$C/aarch64-$1"; }; done
cat > "$S/cross.ini" <<I
[binaries]
c = '$C/aarch64-clang'
cpp = '$C/aarch64-clang++'
ar = 'llvm-ar-15'
strip = 'llvm-strip-15'
pkg-config = 'pkg-config'
[properties]
sys_root = '$S'
pkg_config_libdir = '$S/usr/lib/pkgconfig:$S/usr/share/pkgconfig'
[host_machine]
system='linux'
cpu_family='aarch64'
cpu='aarch64'
endian='little'
I
F="-mtune=cortex-a78 -fprofile-use=$HERE/turnip.profdata -Wno-profile-instr-unprofiled -Wno-profile-instr-out-of-date"
echo 'int x;' | "$C/aarch64-clang" $F -Werror -c -x c - -o /dev/null 2>/dev/null || { echo "this clang cannot read turnip.profdata: Turnip will compile shaders slower"; F=-mtune=cortex-a78; }
[ ! -d "$W/build/glslbin" ] || PATH=$W/build/glslbin:$PATH
[ -e "$X/build.ninja" ] || meson setup "$X" "$M" --cross-file "$S/cross.ini" --prefix=/usr --libdir=lib --buildtype=release "-Dc_args=$F" "-Dcpp_args=$F" -Db_lto=false -Db_ndebug=true \
    -Dplatforms=x11 -Dgallium-drivers=zink,virgl,softpipe -Dvulkan-drivers=freedreno -Dfreedreno-kmds=kgsl -Dllvm=disabled -Dglvnd=enabled \
    -Dglx=dri -Degl=enabled -Dgbm=disabled -Dopengl=true -Dgles1=disabled -Dgles2=enabled -Dvideo-codecs= -Dgallium-va=disabled -Dbuild-tests=false -Dtools= -Dvulkan-layers=
ninja -C "$X" -j"$(nproc)"; O=$W/out/mesa; rm -rf "$O"; DESTDIR=$O meson install -C "$X" --no-rebuild >/dev/null
rm -rf "$O"/usr/{include,lib/pkgconfig}; find "$O" -name '*.so*' -type f -exec llvm-strip-15 --strip-unneeded {} +; mkdir -p "$O/usr/lib/nixbox"; touch "$O/usr/lib/nixbox/mesa-ours"; du -sh "$O"
