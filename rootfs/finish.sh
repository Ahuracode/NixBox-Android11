#!/bin/bash
# Turns the installed packages into the root file system of the app: our files, users, no ballast, one archive.
set -euo pipefail
HERE=$(cd "$(dirname "$0")" && pwd); W=${NIX_WORK:-$HOME/nixbox-work}; O=$W/image
sudo rm -rf "$O"; sudo cp -a --reflink=auto "$W/rootfs" "$O"
sudo cp -r --no-preserve=ownership "$HERE/files/." "$O/"
[ -e "$W/out/mesa/usr/lib/nixbox/mesa-ours" ] && sudo rm -f "$O"/usr/lib/libgallium-*.so && sudo cp -a "$W/out/mesa/." "$O/"
[ -d "$W/out/xdriver" ] && sudo cp -a "$W/out/xdriver/." "$O/"
clang-15 --target=aarch64-linux-gnu -fuse-ld=lld -shared -fPIC -Os -s -nostdlib -Wno-incompatible-library-redeclaration -o "$W/out/libpkgroot.so" "$HERE/src/pkgroot.c"
clang-15 --target=aarch64-linux-gnu -fuse-ld=lld -shared -fPIC -Os -s -nostdlib -fno-builtin -fvisibility=hidden -Wno-incompatible-library-redeclaration -o "$W/out/libmanager.so" "$HERE/src/manager.c"
R=$W/rootfs; clang-15 --target=aarch64-linux-gnu --sysroot="$R" -fuse-ld=lld -O2 -s -nostdlib -fPIE -pie -Wl,-dynamic-linker,/lib/ld-linux-aarch64.so.1 -o "$W/out/clipboard" "$R"/usr/lib/{Scrt1,crti}.o "$HERE/src/clipboard.c" -L"$R/usr/lib" -lX11 -lXfixes -lc "$R/usr/lib/crtn.o"
sudo install -m755 "$W/out/"{libpkgroot.so,libmanager.so,clipboard} "$O/usr/lib/nixbox/"; sudo "$HERE/units.sh" "$O"
# Always the latest release of Aurora; AURORA=v0.6.7 takes that one
G=https://github.com/ecooxai/aurora-wm/releases; V=${AURORA:-$(basename "$(curl -fsSL --retry 3 -o /dev/null -w '%{url_effective}' $G/latest)")}
[[ $V == v[0-9]* ]] || { echo "no release of Aurora found: $V" >&2; exit 1; }
N=aurora-wm-$V-linux-aarch64.tar.gz; for f in "$N" "$N.sha256"; do curl -fsSL --retry 3 -o "$W/dl/$f" "$G/download/$V/$f"; done
(cd "$W/dl" && [ "$(sha256sum < "$N" | cut -d' ' -f1)" = "$(cut -d' ' -f1 "$N.sha256")" ]) || { echo "$N: wrong checksum" >&2; exit 1; }; echo "Aurora: $V"
T=$(mktemp -d); tar xzf "$W/dl/$N" -C "$T" --strip-components=1; sudo cp -r "$T" "$O/tmp/aurora"; rm -rf "$T"
docker run --rm --platform linux/arm64 -v "$O:/new" nixbox-arch chroot /new /bin/bash -ec '
  export PATH=/usr/bin; id nixbox >/dev/null 2>&1 || useradd -m -u 1000 -G wheel -s /bin/bash nixbox; echo nixbox:nixbox | chpasswd
  cp -r /etc/skel/.bash* /etc/skel/.config /home/nixbox/; chmod 440 /etc/sudoers.d/nixbox; echo nixbox > /etc/hostname; printf "127.0.0.1 localhost nixbox\n::1 localhost\n" > /etc/hosts
  mkdir -p /android /home/nixbox/.config /run/user/1000 /run/nixbox /var/log/nixbox; ln -sfn /android/storage /home/nixbox/storage
  cd /tmp/aurora; ln -sf /bin/true /tmp/sudo; PATH=/usr/bin NO_RESTART=1 sh ./install.sh >/dev/null 2>&1; cd /; rm -rf /tmp/*
  sed -i "s/^#\?DisableSandbox.*//; s/^\[options\]/[options]\nDisableSandbox\nParallelDownloads = 5/; s/^CheckSpace/#CheckSpace/" /etc/pacman.conf
  sed -i "s|^#\?NoExtract.*|NoExtract = usr/share/man/* usr/share/doc/* usr/share/gtk-doc/* usr/share/info/* usr/share/locale/* !usr/share/locale/locale.alias usr/share/gir-1.0/* usr/share/i18n/locales/* !usr/share/i18n/locales/en_US|" /etc/pacman.conf
  # Taken out through pacman, so that its database stays true and pkg can bring them back. Nothing we run needs them.
  for p in python binutils; do pacman -Q $p >/dev/null 2>&1 && pacman -Rdd --noconfirm $p >/dev/null; done
  # Only the Mesa of Arch needs LLVM; ours is built without it
  [ ! -e /usr/lib/nixbox/mesa-ours ] || pacman -Rdd --noconfirm llvm-libs >/dev/null
  pacman-key --init >/dev/null 2>&1; pacman-key --populate archlinuxarm >/dev/null 2>&1; rm -f /etc/pacman.d/gnupg/S.*; ldconfig'
sudo bash -ec 'cd "$1"
  rm -rf usr/share/{man,doc,gtk-doc,info,gir-1.0,i18n/locales/[!e]*,help,zsh,fish,vim,bash-completion/completions.bak} usr/include usr/lib/*.a usr/lib/*.o usr/lib/udev/hwdb* usr/lib/systemd/{boot,catalog} usr/lib/{cmake,pkgconfig,girepository-1.0} usr/share/{pkgconfig,cmake,iso-codes,glib-2.0/codegen} var/cache/* var/log/*.log usr/lib/firmware usr/lib/libteflon.so boot/* var/lib/pacman/sync etc/ssh/ssh_host_*
  find usr/share/locale -mindepth 1 -maxdepth 1 -type d ! -name "en*" -exec rm -rf {} +; 
  mkdir -p var/log/nixbox var/cache/pacman/pkg; rm -rf dev/* proc/* sys/*; rmdir proc sys; ln -s /proc proc; ln -s /sys sys; mkdir -p dev/shm
  for n in null zero full random urandom tty ptmx pts kgsl-3d0 dma_heap; do ln -s /dev/$n dev/$n; done; ln -s /proc/self/fd dev/fd; for i in 0:stdin 1:stdout 2:stderr; do ln -s /proc/self/fd/${i%%:*} dev/${i##*:}; done
  rm -rf android/storage; ln -s /storage/emulated/0 android/storage; : > etc/machine-id; rm -f etc/resolv.conf; printf "nameserver 8.8.8.8\nnameserver 1.1.1.1\n" > etc/resolv.conf' _ "$O"
echo "size: $(sudo du -sh "$O" | cut -f1)"
sudo tar -C "$O" --numeric-owner -cf - . | zstd -q -T0 -B32M --ultra -${LEVEL:-22} -f -o "$W/out/rootfs.tar.zst"; ls -lh "$W/out/rootfs.tar.zst"
