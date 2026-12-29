#!/bin/bash
# Old-kernel test: boots Ubuntu 18.04's arm64 kernel 4.15 (the nearest packaged kernel to the Galaxy A31's 4.14.186: no
# MAP_FIXED_NOREPLACE, rseq, clone3, pidfd, openat2, faccessat2, close_range) in qemu-system-aarch64 and runs vm-test.sh there.
# This is plain Linux 4.15, not Android: no SELinux policy, no Android seccomp filter, 48-bit VA (Android 4.14 kernels usually 39).
#   run-vm.sh OUT_DIR    (libnixbox.so libunpack.so libnbpty.so rootfs-cli.tar.zst)    NET=0 to skip the network
# The CPU is a Cortex-A57 (ARMv8.0): stricter than the A31's ARMv8.2 cores, it catches ARMv8.1+ instructions. VM_CPU=cortex-a55 for the A31's.
# Needs qemu-system-aarch64, busybox (static), curl, cpio. With KVM on an arm64 host it is fast; under TCG it takes several minutes.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd); O=$(cd "$1" && pwd); W=${VM_WORK:-$O/vm414}; mkdir -p "$W"; cd "$W"
K=linux-image-4.15.0-213-generic_4.15.0-213.224_arm64.deb M=linux-modules-4.15.0-213-generic_4.15.0-213.224_arm64.deb P=http://ports.ubuntu.com/ubuntu-ports/pool/main/l/linux/
for f in $K $M; do [ -s $f ] || curl -fsSL --retry 3 -o $f $P$f; done
if [ ! -e Image ]; then rm -rf x; mkdir x; for f in $K $M; do (cd x && ar x ../$f && tar xf data.tar.* && rm -f data.tar.* control.tar.* debian-binary); done; zcat x/boot/vmlinuz-* > Image; fi
BB=$(command -v busybox); file -L "$BB" | grep -q "statically linked" || { echo "needs a static busybox (apt install busybox-static)"; exit 1; }
rm -rf ird; mkdir -p ird/{bin,dev,proc,sys,tmp,data,nb,etc,usr/share/udhcpc}; cp "$BB" ird/bin/busybox
cp "$O"/libnixbox.so "$O"/libunpack.so "$O"/libnbpty.so "$O"/rootfs-cli.tar.zst ird/nb/; cp "$here/../cli-suite.sh" "$here/vm-test.sh" ird/nb/
find x/lib/modules -name virtio_net.ko -exec cp {} ird/ \;
cat > ird/usr/share/udhcpc/default.script <<'S'
#!/bin/sh
[ "$1" = bound ] && { ip addr add $ip/${mask:-24} dev $interface; [ -n "$router" ] && ip route add default via ${router%% *}; for d in $dns; do echo "nameserver $d" >> /etc/resolv.conf; done; }
exit 0
S
chmod +x ird/usr/share/udhcpc/default.script
cat > ird/init <<S
#!/bin/busybox sh
/bin/busybox --install -s /bin
mount -t proc proc /proc; mount -t sysfs sys /sys; mount -t devtmpfs dev /dev; mkdir -p /dev/pts /dev/shm
mount -t devpts devpts /dev/pts -o gid=5,mode=620,ptmxmode=666; mount -t tmpfs tmpfs /dev/shm; chmod 1777 /dev/shm /tmp
mount -t tmpfs -o size=2600m tmpfs /data; chown 1000:1000 /data
date -s @$(date +%s) >/dev/null     # the clock (this kernel has no RTC driver built in), for TLS certificates
if [ "${NET:-1}" = 1 ]; then insmod /virtio_net.ko && ip link set eth0 up && udhcpc -q -i eth0 -n -t 5 -s /usr/share/udhcpc/default.script >/dev/null 2>&1; fi
echo "t:x:1000:1000::/data:/bin/sh" > /etc/passwd; echo "t:x:1000:" > /etc/group
echo "=== vm-test start"; su t -c "env NET=${NET:-1} FULL=${FULL:-0} sh /nb/vm-test.sh" 2>&1; echo "=== vm-test end"
poweroff -f
S
chmod +x ird/init; (cd ird && find . | cpio -o -H newc 2>/dev/null) > initrd.cpio
ACC="-accel tcg,thread=multi -cpu ${VM_CPU:-cortex-a57}"; [ -w /dev/kvm ] && ACC="-accel kvm -cpu host"
timeout ${VM_TIMEOUT:-3000} qemu-system-aarch64 -M virt $ACC -smp ${VM_CPUS:-4} -m 3584 -kernel Image -initrd initrd.cpio -append "console=ttyAMA0 rdinit=/init quiet" \
    -netdev user,id=n0 -device virtio-net-pci,netdev=n0 -nographic -no-reboot | tee vm.log | grep -E "^(PASS|FAIL|SKIP|kernel|suite|===)"
grep -q "kernel-vm: 0 failed" vm.log
