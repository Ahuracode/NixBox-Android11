#!/bin/bash
# Turns the installed packages ($NIX_WORK/rootfs, from build.sh) into the CLI root file system of the app: our files, the user nixbox,
# two locales, no documentation or caches, one archive: $NIX_WORK/out/rootfs-cli.tar.zst.
# Runs on an aarch64 Linux host as root or with sudo (it runs localedef and ldconfig of the new system in a chroot).
#   VERSION=2026.12.29 (default: today)   LEVEL=19 (zstd level)
set -euo pipefail
HERE=$(cd "$(dirname "$0")" && pwd); W=${NIX_WORK:-$HOME/nixbox-work}; O=$W/image-cli; VERSION=${VERSION:-$(date +%Y.%m.%d)}
S=; [ "$(id -u)" = 0 ] || S=sudo
CC=${CC:-clang}
$S rm -rf "$O"; $S cp -a "$W/rootfs" "$O"
B=$W/alarm
# Taken out through pacman, so that its database stays true and `pkg i` brings them back when something needs them.
# Nothing in the base runs them: binutils is for compiling (pkg i gcc pulls it in), perl only serves rarely used
# git commands (send-email, svn), pinentry/libsecret/glib2 only ask for GnuPG passphrases on a desktop.
TRIM="binutils perl perl-error perl-timedate perl-mailtools db5.3 pinentry libsecret glib2 libsysprof-capture"
$S mkdir -p "$B/new"; $S mount --bind "$O" "$B/new"; trap '$S umount -l "$B/new" 2>/dev/null || true' EXIT
for p in $TRIM; do $S chroot "$B" pacman -r /new -Q "$p" >/dev/null 2>&1 && $S chroot "$B" pacman -r /new -Rdd --noconfirm --noscriptlet "$p" >/dev/null; done
# C headers, start files and static parts of the C library and the kernel headers stay, so that `pkg i gcc` compiles at once; the rest goes
$S chroot "$B" pacman -r /new -Qlq glibc linux-api-headers libxcrypt | sed 's|^/new/|/|' | grep -E '^/usr/include/.*[^/]$|^/usr/lib/[^/]*\.o$|^/usr/lib/libc_nonshared\.a$' | sed 's|^/||' > "$W/keep-headers.txt"
$S umount -l "$B/new"; trap - EXIT
$S cp -r --no-preserve=ownership "$HERE/files/." "$O/"
T="--target=aarch64-linux-gnu -fuse-ld=lld -s -nostdlib -Wno-incompatible-library-redeclaration"
mkdir -p "$W/out"; $CC $T -shared -fPIC -Os -o "$W/out/libpkgroot.so" "$HERE/src/pkgroot.c"
$S install -m755 "$W/out/libpkgroot.so" "$O/usr/lib/nixbox/"
$S install -D -m755 "$HERE/../tests/cli-suite.sh" "$O/usr/lib/nixbox/tests/cli-suite.sh"      # the in-Linux test suite, for tests/android11/run.sh
$S bash -ec 'cd "$1"; V=$2
  echo "$V-cli" > usr/lib/nixbox/version
  if ! grep -q ^nixbox: etc/passwd; then
    echo "nixbox:x:1000:1000::/home/nixbox:/bin/zsh" >> etc/passwd; echo "nixbox:x:1000:" >> etc/group; echo "nixbox:!*::" >> etc/gshadow
    sed -i "s/^wheel:x:\([0-9]*\):.*/wheel:x:\1:nixbox/" etc/group; sed -i "s/^\(wheel:[^:]*:[^:]*\):.*/\1:nixbox/" etc/gshadow
    echo "nixbox:$(openssl passwd -6 nixbox):20000:0:99999:7:::" >> etc/shadow
  fi
  mkdir -p home/nixbox android run/user/1000 run/nixbox var/log/nixbox/sv; cp -r etc/skel/.bash* etc/skel/.zshrc home/nixbox/; grep -qx /bin/zsh etc/shells || echo /bin/zsh >> etc/shells; mkdir -p var/lib/nixbox; touch var/lib/nixbox/zsh-default; ln -sfn /android/storage home/nixbox/Android
  chmod 700 home/nixbox; chown -R -h 1000:1000 home/nixbox run/user/1000
  bash usr/lib/nixbox/sysusers .     # the users and groups of sysusers.d (alpm, nobody, wheel ...), without systemd
  chown 0:0 etc/sudoers.d/nixbox; chmod 440 etc/sudoers.d/nixbox
  echo galaxy-a31 > etc/hostname; printf "127.0.0.1 localhost galaxy-a31\n::1 localhost\n" > etc/hosts
  [ -e etc/os-release ] || ln -s ../usr/lib/os-release etc/os-release
  # BusyBox: one 1 MB program in place of packages that would add tens of MB; only applets that no package of the base provides are linked
  for a in hostname nslookup vi ifconfig netstat traceroute nc unzip; do [ -e usr/bin/$a ] || ln -s busybox usr/bin/$a; done
  # Locales: English and Persian, both UTF-8; nothing else
  printf "en_US.UTF-8 UTF-8\nfa_IR.UTF-8 UTF-8\n" > etc/locale.gen; echo LANG=en_US.UTF-8 > etc/locale.conf
  rm -f usr/lib/locale/locale-archive
  chroot . /usr/bin/localedef -i en_US -f UTF-8 en_US.UTF-8; chroot . /usr/bin/localedef -i fa_IR -f UTF-8 fa_IR.UTF-8
  chroot . /usr/bin/locale -a | grep -qx en_US.utf8; chroot . /usr/bin/locale -a | grep -qx fa_IR.utf8
  # no download sandbox (Landlock and a dropped user need kernel features and rights an app lacks), no free-space check (no mounts)
  sed -i "s/^#\?DisableSandbox.*//; s/^\[options\]/[options]\nDisableSandbox\nParallelDownloads = 5/; s/^CheckSpace/#CheckSpace/; s/^DownloadUser/#DownloadUser/" etc/pacman.conf
  sed -i "s|^#\?NoExtract.*|NoExtract = usr/share/man/* usr/share/doc/* usr/share/gtk-doc/* usr/share/info/* usr/share/help/* usr/share/locale/* !usr/share/locale/locale.alias !usr/share/locale/en* !usr/share/locale/fa* usr/share/i18n/locales/* !usr/share/i18n/locales/en_US !usr/share/i18n/locales/fa_IR !usr/share/i18n/locales/i18n* !usr/share/i18n/locales/iso14651_t1* !usr/share/i18n/locales/translit_*|" etc/pacman.conf
  find usr/include \( -type f -o -type l \) | grep -vxFf "$3" | xargs -r rm -f; find usr/include -depth -type d -empty -delete
  for f in usr/lib/*.a usr/lib/*.o; do grep -qxF "$f" "$3" || rm -f "$f"; done
  rm -rf usr/share/{man,doc,gtk-doc,info,help,gir-1.0,fish} usr/lib/{cmake,pkgconfig,girepository-1.0} usr/share/{pkgconfig,cmake,iso-codes} \
         var/cache/* var/log/*.log boot/* var/lib/pacman/sync etc/ssh/ssh_host_* usr/lib/udev/hwdb* usr/lib/systemd/{boot,catalog} etc/pacman.d/gnupg
  find usr/share/locale -mindepth 1 -maxdepth 1 -type d ! -name "en*" ! -name "fa*" -exec rm -rf {} +
  find usr/share/i18n/locales -mindepth 1 -maxdepth 1 ! -name en_US ! -name fa_IR ! -name "i18n*" ! -name "iso14651_t1*" ! -name "translit_*" -exec rm -rf {} + 2>/dev/null || true
  find usr/share/i18n/charmaps -mindepth 1 ! -name "UTF-8*" -delete 2>/dev/null || true
  find . -xdev -name __pycache__ -prune -exec rm -rf {} +
  chroot . /usr/bin/ldconfig
  # every program and library of the base finds the libraries it links: catches a package trimmed too much
  mount --bind /dev dev; missing=$(chroot . /bin/bash -c '"'"'for f in /usr/bin/* /usr/lib/*.so* /usr/lib/ssh/* /usr/lib/git-core/*; do [ -f "$f" ] && [ ! -L "$f" ] && head -c4 "$f" | grep -q ELF && /usr/lib/ld-linux-aarch64.so.1 --list "$f" 2>/dev/null | grep "not found" | sed "s|^|$f: |"; done'"'"' | sort -u || true); umount dev
  [ -z "$missing" ] || { echo "missing libraries:"; echo "$missing"; exit 1; }; echo "library check: every ELF file finds its libraries"
  # zsh, the login shell: its function library survived the trimming (0.3.1 lost /usr/share/zsh and printed "vcs_info: function
  # definition file not found" at every prompt), and an interactive zsh starts without one error line
  for f in usr/share/zsh/functions/VCS_Info/vcs_info usr/share/zsh/functions/Zle/up-line-or-beginning-search usr/share/zsh/functions/Completion/compinit \
           usr/share/zsh/plugins/zsh-autosuggestions/zsh-autosuggestions.zsh usr/share/zsh/plugins/zsh-syntax-highlighting/zsh-syntax-highlighting.zsh etc/zsh/zshrc usr/lib/nixbox/termux-api; do
    [ -e "$f" ] || { echo "zsh check: $f is missing"; exit 1; }; done
  mkdir -p tmp/zt; zerr=$(chroot . /usr/bin/env -i HOME=/tmp/zt TERM=xterm-256color PATH=/usr/bin /bin/zsh -ic "print -P \"\$PROMPT\" >/dev/null; zle -l up-line-or-beginning-search >/dev/null; vcs_info" 2>&1 </dev/null | grep -v "^$" | grep -vi "motd\|welcome" || true); rm -rf tmp/zt
  if printf "%s" "$zerr" | grep -qi "not found\|error\|no such"; then echo "zsh check: an interactive zsh prints errors:"; echo "$zerr"; exit 1; fi; echo "zsh check: functions and plugins load"
  mkdir -p var/log/nixbox var/cache/pacman/pkg; rm -rf dev/* proc/* sys/* tmp/*; rmdir proc sys; ln -s /proc proc; ln -s /sys sys; mkdir -p dev/shm
  for n in null zero full random urandom tty ptmx pts; do ln -s /dev/$n dev/$n; done; ln -s /proc/self/fd dev/fd; for i in 0:stdin 1:stdout 2:stderr; do ln -s /proc/self/fd/${i%%:*} dev/${i##*:}; done
  rm -rf android/storage; ln -s /storage/emulated/0 android/storage; : > etc/machine-id; rm -f etc/resolv.conf; printf "nameserver 8.8.8.8\nnameserver 1.1.1.1\n" > etc/resolv.conf' _ "$O" "$VERSION" "$W/keep-headers.txt"
echo "cli $VERSION: $($S du -sh "$O" | cut -f1) ($($S du -sb "$O" | cut -f1) bytes)"
$S tar -C "$O" --numeric-owner -cf - . | zstd -q -T0 -B32M --ultra -${LEVEL:-19} -f -o "$W/out/rootfs-cli.tar.zst"; ls -l "$W/out/rootfs-cli.tar.zst"
