#!/bin/sh
# Runs inside the old-kernel VM (BusyBox sh, as uid 1000): the same engine checks as tests/host/run-host.sh, on Linux 4.15.
# /nb has libnixbox.so libunpack.so libnbpty.so rootfs-cli.tar.zst cli-suite.sh; /data is a tmpfs owned by uid 1000.
O=/nb; R=/data/r; L=$O/libnixbox.so; f=0
res() { echo "$1 $2"; [ "$1" = FAIL ] && f=$((f + 1)); return 0; }
ENVS="HOME=/home/nixbox USER=nixbox LOGNAME=nixbox SHELL=/bin/bash TERM=xterm-256color LANG=en_US.UTF-8 PATH=/usr/local/sbin:/usr/local/bin:/usr/bin"
start_init() { rm -f $R/run/nixbox/ready; env -i PATH=/usr/bin TZ=UTC $L $R 0 / /usr/lib/nixbox/init > /data/init.out 2>&1 & i=0; while [ $i -lt 600 ]; do [ -e $R/run/nixbox/ready ] && return 0; sleep 0.2; i=$((i+1)); done; return 1; }
echo "kernel: $(uname -r) ($(uname -m)), uid $(id -u)"
mkdir -p $R; t0=$(date +%s); $O/libunpack.so - $R < $O/rootfs-cli.tar.zst && res PASS "unpack with libunpack.so ($(( $(date +%s) - t0 )) s)" || res FAIL "unpack"
cp $O/cli-suite.sh $R/tmp/
echo "nameserver 10.0.2.3" > $R/etc/resolv.conf     # qemu's DNS, as the app writes Android's DNS servers there
start_init && res PASS "init ready on $(uname -r)" || { res FAIL "init"; cat /data/init.out; tail -20 $R/var/log/nixbox/init.log; }
out=$( (printf 'echo PTY-$((6*7)); stty size; exit 3\n'; sleep 8) | env -i $ENVS $O/libnbpty.so 30 100 $L $R 1000 /home/nixbox /bin/bash --login 2>&1 | tr -d '\r')
echo "$out" | grep -q PTY-42 && res PASS "pty relay: shell runs" || res FAIL "pty relay: $out"
echo "$out" | tr -d '\033' | grep -q 'nixbox@galaxy-a31' && res PASS "pty relay: prompt nixbox@galaxy-a31:~\$" || res FAIL "pty relay: prompt"
env -i $ENVS NET=${NET:-1} FULL=${FULL:-0} $L $R 1000 /home/nixbox /bin/bash --login /tmp/cli-suite.sh 2>&1; s=$?; f=$((f + s))
env -i $ENVS $L $R 1000 /home/nixbox /bin/bash -lc 'sudo -n nbsv start sshd' >/dev/null 2>&1; sleep 2
env -i $ENVS $L $R 1000 /home/nixbox /bin/bash -lc 'nbsv status sshd' | grep -q running && res PASS "nbsv start sshd" || res FAIL "sshd: $(tail -5 $R/var/log/nixbox/sv/sshd.log)"
env -i $ENVS $L $R 1000 /home/nixbox /bin/bash -lc 'sudo -n nbsv stop sshd' >/dev/null 2>&1
p=$(cat $R/run/nixbox/init.pid); kill -TERM $p; sleep 2
start_init && res PASS "restart: init ready again" || res FAIL "restart"
env -i $ENVS $L $R 1000 /home/nixbox /bin/bash -lc 'test -s ~/.nixbox-suite-marker' && res PASS "home folder kept across restart" || res FAIL "marker"
p=$(cat $R/run/nixbox/init.pid); kill -9 $p; sleep 1; start_init && res PASS "recovery after kill -9 of init" || res FAIL "recovery"
echo "kernel-vm: $f failed"
