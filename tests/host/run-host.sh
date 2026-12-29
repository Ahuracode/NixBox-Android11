#!/bin/bash
# Runs NixBox CLI's native runtime on an ARM64 Linux host (no Android): unpacks the root file system with libunpack.so, starts the
# init with libnixbox.so, opens a shell through the pty relay libnbpty.so, runs tests/cli-suite.sh as nixbox, then checks a restart,
# a killed init and the persistence of the home folder. This tests the engine (loader, seccomp layer, unpacker, relay, nbsv),
# not Android: SELinux, Android's own seccomp filter and the app are not part of it.
#   run-host.sh OUT_DIR [ROOTFS.tar.zst]     OUT_DIR has libnixbox.so libunpack.so libnbpty.so (core/build.sh)
#   NET=0 / FULL=1 are passed to the suite. KEEP=1 keeps the unpacked system.
#   WRAP=path/to/a11filter runs every program under Android 11's app seccomp filter (tests/android11-seccomp), as the phone does.
set -uo pipefail
here=$(cd "$(dirname "$0")" && pwd); O=$1; Z=${2:-$O/rootfs-cli.tar.zst}
[ "$(uname -m)" = aarch64 ] || { echo "run-host.sh: needs an aarch64 host"; exit 2; }
T=$(mktemp -d); R=$T/r; mkdir -p "$R"; L=$O/libnixbox.so; W=${WRAP:-}
[ -z "$W" ] || echo "all programs run under: $W (Android 11 app seccomp filter)"
cleanup() { pkill -9 -f "$R" 2>/dev/null; [ -n "${KEEP:-}" ] && echo "kept: $R" || { chmod -R u+rwX "$T" 2>/dev/null; rm -rf "$T"; }; }
trap cleanup EXIT
fails=0; res() { echo "$1 $2"; if [ "$1" = FAIL ]; then fails=$((fails + 1)); fi; return 0; }
start_init() { rm -f "$R/run/nixbox/ready"; (env -i PATH=/usr/bin TZ=UTC $W "$L" "$R" 0 / /usr/lib/nixbox/init > "$T/init.out" 2>&1 &); for i in $(seq 100); do [ -e "$R/run/nixbox/ready" ] && return 0; sleep 0.1; done; return 1; }
ENVS="HOME=/home/nixbox USER=nixbox LOGNAME=nixbox SHELL=/bin/bash TERM=xterm-256color LANG=en_US.UTF-8 PATH=/usr/local/sbin:/usr/local/bin:/usr/bin"
pty() { env -i $ENVS $W "$O/libnbpty.so" "$@"; }
guest() { env -i HOME=/home/nixbox USER=nixbox LOGNAME=nixbox SHELL=/bin/bash TERM=xterm-256color LANG=en_US.UTF-8 PATH=/usr/local/sbin:/usr/local/bin:/usr/bin NET=${NET:-1} FULL=${FULL:-0} $W "$L" "$R" 1000 /home/nixbox "$@"; }
initpid() { cat "$R/run/nixbox/init.pid" 2>/dev/null; }

t0=$(date +%s.%N); cat "$Z" | $W "$O/libunpack.so" - "$R"; rc=$?; t1=$(date +%s.%N)
[ $rc = 0 ] && touch "$R/.complete" && res PASS "unpack rootfs with libunpack.so ($(du -sb "$R" | cut -f1) bytes, $(printf %.1f "$(echo "$t1 - $t0" | bc)") s)" || res FAIL "unpack (code $rc)"
cp "$here/../cli-suite.sh" "$R/tmp/cli-suite.sh"
start_init && res PASS "init ready (nbsv), pid $(initpid)" || { res FAIL "init did not become ready"; cat "$T/init.out"; exit 1; }

# the shell through the pseudo-terminal relay, as the app opens it
out=$( (printf 'echo PTY-$((6*7)); stty size; tty; exit 3\n'; sleep 5) | pty 30 100 "$L" "$R" 1000 /home/nixbox /bin/bash --login 2>&1 | tr -d '\r'; exit ${PIPESTATUS[1]}); code=$?
echo "$out" | grep -q "PTY-42" && res PASS "pty relay: login shell runs commands" || res FAIL "pty relay: $out"
echo "$out" | sed 's/\x1b\[[0-9;]*m//g' | grep -q "nixbox@galaxy-a31:~\\$" && res PASS "pty relay: prompt nixbox@galaxy-a31:~\$" || res FAIL "pty relay: no prompt"
echo "$out" | grep -qE "(^|[^0-9])30 100$" && res PASS "pty relay: terminal size 30x100" || res FAIL "pty relay: size ($(echo "$out" | grep -E '^[0-9]+ [0-9]+' | head -1))"
echo "$out" | grep -q "/dev/pts/" && res PASS "pty relay: controlling terminal is a pts" || res FAIL "pty relay: tty"
[ $code = 3 ] && res PASS "pty relay: exit code of the shell (3)" || res FAIL "pty relay: exit code $code"
out=$( (printf 'stty size\n'; sleep 0.5; printf '\xff\x00\x28\x00\x50'; sleep 0.3; printf 'stty size\nexit\n'; sleep 5) | pty 24 80 "$L" "$R" 1000 /home/nixbox /bin/bash --login 2>&1 | tr -d '\r')
echo "$out" | grep -qE "(^|[^0-9])40 80$" && res PASS "pty relay: resize frame sets 40x80" || res FAIL "pty relay: resize ($(echo "$out" | grep -E '^[0-9]+ [0-9]+' | tr '\n' ' '))"

# the suite
guest /bin/bash --login /tmp/cli-suite.sh > "$T/suite.out" 2>&1; sf=$?
cat "$T/suite.out"; [ $sf = 0 ] || fails=$((fails + sf))

# sshd as an nbsv service
guest /bin/bash -lc 'sudo -n nbsv start sshd' > "$T/ssh.out" 2>&1; sleep 1
guest /bin/bash -lc 'nbsv status sshd' | grep -q running && res PASS "nbsv start sshd (port 8022)" || res FAIL "sshd: $(cat "$T/ssh.out"; tail -5 "$R/var/log/nixbox/sv/sshd.log" 2>/dev/null)"
guest /bin/bash -lc 'ssh-keygen -q -t ed25519 -N "" -f ~/.ssh/id_t <<< y >/dev/null 2>&1; mkdir -p ~/.ssh; cat ~/.ssh/id_t.pub >> ~/.ssh/authorized_keys; chmod 600 ~/.ssh/authorized_keys; ssh -i ~/.ssh/id_t -p 8022 -o StrictHostKeyChecking=no -o UserKnownHostsFile=/dev/null -o BatchMode=yes -o LogLevel=ERROR nixbox@127.0.0.1 "echo SSH-OK \$(id -un)"' > "$T/ssh2.out" 2>&1
grep -q "SSH-OK nixbox" "$T/ssh2.out" && res PASS "ssh login to the local sshd (key)" || res FAIL "ssh login: $(tail -3 "$T/ssh2.out" | tr '\n' ' ')"
guest /bin/bash -lc 'sudo -n nbsv stop sshd' >/dev/null 2>&1

# restart: end the init (as the app does when it shuts down), start again, the home folder is kept
p=$(initpid); kill -TERM "$p" 2>/dev/null; sleep 1; pkill -9 -f "$R/" 2>/dev/null; sleep 0.5
start_init && res PASS "restart: init ready again" || res FAIL "restart"
guest /bin/bash -lc 'test -s ~/.nixbox-suite-marker' && res PASS "persistent home folder across restart" || res FAIL "marker lost"
# kill -9 of the init (the phone killing the runtime): a new start recovers
p=$(initpid); kill -9 "$p"; sleep 0.5; start_init && res PASS "recovery after kill -9 of init" || res FAIL "recovery"
guest /bin/bash -lc 'echo ok' | grep -q ok && res PASS "shell works after recovery" || res FAIL "shell after recovery"
echo "host: $fails failed"; exit $fails
