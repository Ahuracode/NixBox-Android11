#!/bin/bash
# Makes nixbox-cli-base, an empty pacman package that stands in for systemd and the D-Bus units.
# pacman (7.x), libpcap and dbus name systemd / dbus-units as dependencies, but NixBox CLI has no systemd: its own service
# manager is nbsv (rootfs/files/usr/bin/nbsv). With this package pacman and `pkg` see the dependency met and never pull
# systemd (about 50 MiB) into the system. Libraries (systemd-libs, dbus) stay real packages.
# Usage: stub.sh OUT_DIR   (runs bsdtar from the host or from the builder chroot)
set -euo pipefail
O=$1; V=1.0-1; T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
cat > "$T/.PKGINFO" <<EOF
pkgname = nixbox-cli-base
pkgbase = nixbox-cli-base
pkgver = $V
pkgdesc = NixBox CLI: stands in for systemd and dbus-units (the service manager is nbsv)
url = https://github.com/Ahuracode/NixBox-CLI-A31
builddate = $(date +%s)
packager = NixBox CLI build
size = 0
arch = any
provides = systemd=999
provides = dbus-units
EOF
mkdir -p "$T/usr/share/nixbox"; echo "This system has no systemd; services are run by nbsv. See: nbsv help" > "$T/usr/share/nixbox/no-systemd"
cd "$T"; LANG=C bsdtar -czf .MTREE --format=mtree --options='!all,use-set,type,uid,gid,mode,time,size,md5,sha256,link' .PKGINFO usr
LANG=C bsdtar -cf - .MTREE .PKGINFO usr | zstd -q -19 -o "$O/nixbox-cli-base-$V-any.pkg.tar.zst"
echo "$O/nixbox-cli-base-$V-any.pkg.tar.zst"
