#!/bin/bash
# tests/core/run-core.sh OUT: tests of the native runtime's memory and pty fixes, on any ARM64 Linux (GitHub's runner, a phone's shell with
# python3, zstd and clang). OUT holds libnixbox.so, libunpack.so and libnbpty.so from core/build.sh. Each test failed before its fix.
#   1 pty      a program that writes much before it reads: the relay must not hang with its input queue full (it spun on EAGAIN, forever)
#   2 shebang  a "#!" line with a 240-byte argument (it overflowed a 128-byte buffer: the interpreter's name was overwritten, ENOENT)
#   3 unpack   a GNU long name longer than the name buffer (8 KB; up to 64 KB were copied in)
#   4 unpack   a pax record whose length runs past its header (written past the header's end)
#   5 unpack   root + name longer than the path buffer (written past it)
#   6 shm      shmat with the attachment table full must be refused and leave nothing mapped (it stayed mapped, shmdt could not find it)
#   7 pty      the app closes a session whose job is stopped (^Z), or that ignores SIGHUP: the relay must end (it waited forever)
#   9 sysv     semaphores and message queues (Android forbids them; NixBox emulates them): values, all-or-nothing, waiting across
#              processes, ^C, timeouts, EIDRM, queue types and limits
#  10 armv8.0  no ARMv8.1 atomics (LSE) in the runtime: they end in SIGILL on Cortex-A53 phones (the A31's Helio P65 has A75/A55)
#   8 sysusers a sysusers.d line with $(...) in it must stay text (sysusers ran it through eval)
set -uo pipefail
OUT=$(cd "${1:?usage: run-core.sh OUT}" && pwd); T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
pass=0; fail=0
ok() { echo "PASS $1"; pass=$((pass + 1)); }
bad() { echo "FAIL $1: $2"; fail=$((fail + 1)); }

# 1 pty: 3 MB of output before the program reads 100 KB of input
python3 - "$OUT/libnbpty.so" > "$T/pty.txt" <<'EOF'
import subprocess, sys, threading
p = subprocess.Popen([sys.argv[1], "24", "80", "/bin/sh", "-c", "stty -echo; head -c 3000000 /dev/zero | tr '\\0' x; echo; wc -l"],
                     stdin=subprocess.PIPE, stdout=subprocess.PIPE)
out = []; r = threading.Thread(target=lambda: out.append(p.stdout.read()), daemon=True); r.start()
def feed():
    try: p.stdin.write(b"line\n" * 20000 + b"\x04"); p.stdin.flush()
    except Exception: pass
threading.Thread(target=feed, daemon=True).start()
try: p.wait(timeout=60)
except subprocess.TimeoutExpired: print("hang"); p.kill(); sys.exit()
r.join(10); d = out[0] if out else b""
print("rc", p.returncode, "x", d.count(b"x"), "lines", d.split()[-1].decode() if d.split() else "")
EOF
read -r a rc b x c lines < "$T/pty.txt"
if [ "$a" = rc ] && [ "$rc" = 0 ] && [ "$x" -ge 3000000 ] && [ "$lines" = 20000 ]; then ok "1 pty: no hang, 3 MB out and 20000 lines in"; else bad "1 pty" "$(cat "$T/pty.txt")"; fi

# 2 shebang (the host itself as the root file system)
long=$(head -c 240 /dev/zero | tr '\0' A); printf '#!/bin/echo %s\n' "$long" > "$T/s.sh"; chmod +x "$T/s.sh"
got=$(timeout 20 "$OUT/libnixbox.so" / "$(id -u)" "$T" "$T/s.sh" 2>&1)
[ "$got" = "$long $T/s.sh" ] && ok "2 shebang: 240-byte argument" || bad "2 shebang" "$got"

# 3-5 unpack: refused before anything is copied (before, the copy ran past the buffer and only creating the file failed); a normal archive still unpacks
python3 - "$T" <<'EOF'
import io, sys, tarfile
t = sys.argv[1]
def add(tf, name, data=b"hi\n"):
    i = tarfile.TarInfo(name); i.size = len(data); i.mode = 0o644; tf.addfile(i, io.BytesIO(data))
with tarfile.open(t + "/ok.tar", "w", format=tarfile.GNU_FORMAT) as tf: add(tf, "dir/" + "n" * 200)     # a long name (over 100 bytes) that fits
with tarfile.open(t + "/longname.tar", "w", format=tarfile.GNU_FORMAT) as tf: add(tf, "a/" * 6000 + "f")
with tarfile.open(t + "/deep.tar", "w", format=tarfile.GNU_FORMAT) as tf: add(tf, "b/" * 4090 + "f")  # fits the name buffer, not root + name
def block(name, typ, size):
    h = bytearray(512); h[0:len(name)] = name.encode(); h[100:108] = b"0000644\0"; h[124:136] = b"%011o\0" % size; h[156:157] = typ
    h[257:263] = b"ustar\0"; h[263:265] = b"00"; h[148:156] = b" " * 8; h[148:156] = b"%06o\0 " % sum(h); return bytes(h)
rec = b"9999 path=x\n"              # says 9999 bytes; the header has 12
bad = block("pax", b"x", len(rec)) + rec + b"\0" * (512 - len(rec)) + block("f", b"0", 0) + b"\0" * 1024
open(t + "/pax.tar", "wb").write(bad)
EOF
for f in ok longname deep pax; do zstd -q -f "$T/$f.tar" -o "$T/$f.tar.zst"; done
root="$T/r$(head -c 40 /dev/zero | tr '\0' r)"
timeout 30 "$OUT/libunpack.so" "$T/ok.tar.zst" "$root" > /dev/null 2>"$T/e"; rc=$?
[ $rc = 0 ] && [ -f "$root/dir/$(head -c 200 /dev/zero | tr '\0' n)" ] && ok "unpack: a 200-byte name still unpacks" || bad "unpack ok" "rc $rc $(cat "$T/e")"
n=3; for f in longname pax deep; do
    timeout 30 "$OUT/libunpack.so" "$T/$f.tar.zst" "$root" > /dev/null 2>"$T/e"; rc=$?
    [ $rc = 1 ] && grep -qE '^unpack: (name too long|bad pax header|path too long)' "$T/e" && ok "$n unpack $f: refused ($(head -c 60 "$T/e"))" || bad "$n unpack $f" "rc $rc $(head -c 200 "$T/e")"; n=$((n + 1))
done

CC=${CC:-clang}
# 6 shm: 512 attachments fill the table; the 513th is refused, and nothing more is mapped
cat > "$T/shm.c" <<'EOF'
#include <stdio.h>
#include <sys/shm.h>
#include <errno.h>
static int maps(void) { FILE *f = fopen("/proc/self/maps", "r"); int n = 0, c; while ((c = fgetc(f)) != EOF) n += c == '\n'; fclose(f); return n; }
int main(void) {
    int id = shmget(IPC_PRIVATE, 4096, IPC_CREAT | 0600); if (id < 0) { perror("shmget"); return 1; }
    for (int i = 0; i < 512; i++) if (shmat(id, 0, 0) == (void *)-1) { printf("attach %d: %d\n", i, errno); return 1; }
    int before = maps(); void *p = shmat(id, 0, 0); int e = errno, after = maps();
    shmctl(id, IPC_RMID, 0);
    printf("%s %d %d\n", p == (void *)-1 ? "refused" : "attached", before, after);
    return !(p == (void *)-1 && e == EMFILE && after == before);
}
EOF
mkdir -p "$T/shmroot/dev/shm"
if $CC -O2 -static "$T/shm.c" -o "$T/shmroot/shm" 2>"$T/e"; then
    got=$(timeout 30 "$OUT/libnixbox.so" "$T/shmroot" "$(id -u)" / /shm 2>&1) && ok "6 shm: full table refused, nothing left mapped ($got)" || bad "6 shm" "$got"
else bad "6 shm" "no static libc: $(head -c 200 "$T/e")"; fi

# 7 pty: a stopped job and a job that ignores SIGHUP, then the app closes the session
s=$(date +%s); printf '\032' | timeout 20 "$OUT/libnbpty.so" 24 80 /bin/sh -c 'sleep 1; cat > /dev/null' > /dev/null; a=$?
printf 'x\n' | timeout 20 "$OUT/libnbpty.so" 24 80 /bin/sh -c 'trap "" HUP; exec sleep 100' > /dev/null; b=$?; e=$(( $(date +%s) - s ))
[ $a != 124 ] && [ $b != 124 ] && [ $e -lt 15 ] && ok "7 pty: closed session ends (stopped: $a, HUP ignored: $b, ${e}s)" || bad "7 pty" "stopped $a, ignoring HUP $b, ${e}s"

# 8 sysusers (rootfs/files/usr/lib/nixbox/sysusers)
S=$(dirname "$0")/../../rootfs/files/usr/lib/nixbox/sysusers; R=$T/su; mkdir -p "$R/etc" "$R/usr/lib/sysusers.d"
printf 'g grp 777\nu pwn - "x $(touch %s/PWNED) y" /home/pwn\n' "$T" > "$R/usr/lib/sysusers.d/x.conf"
bash "$S" "$R" 2>/dev/null
[ ! -e "$T/PWNED" ] && grep -q '^pwn:x:[0-9]*:[0-9]*:x $(touch' "$R/etc/passwd" && grep -q '^grp:x:777:' "$R/etc/group" && ok "8 sysusers: \$(...) stays text, users and groups made" || bad "8 sysusers" "$( [ -e "$T/PWNED" ] && echo ran the command; cat "$R/etc/passwd" 2>/dev/null | head -3)"

# 9 sysv semaphores and message queues, in a root of their own (the host's libc, linked statically)
mkdir -p "$T/ipcroot/dev/shm"
if $CC -O2 -static -pthread "$(dirname "$0")/sysv-ipc.c" -o "$T/ipcroot/ipc" 2>"$T/e"; then
    got=$(timeout 60 "$OUT/libnixbox.so" "$T/ipcroot" "$(id -u)" / /ipc 2>&1) && ok "9 sysv: semaphores and message queues ($got)" || bad "9 sysv" "$got"
else bad "9 sysv" "cannot compile: $(head -c 200 "$T/e")"; fi

# 10 ARMv8.0 code only
OBJDUMP=${OBJDUMP:-llvm-objdump}
if command -v "$OBJDUMP" > /dev/null; then
    n=$(for f in nixbox unpack nbpty; do "$OBJDUMP" -d "$OUT/lib$f.so"; done | grep -cE '\s(cas|casa|casal|casl|ldadd|ldadda|ldaddal|ldaddl|swp|swpa|swpal|swpl|ldset|ldseta|ldsetal|ldclr|ldclral|ldeor|ldeoral)[bh]?\s')
    [ "$n" = 0 ] && ok "10 armv8.0: no LSE atomics" || bad "10 armv8.0" "$n LSE instructions"
else bad "10 armv8.0" "no $OBJDUMP"; fi

echo "core: $pass passed, $fail failed"; [ $fail = 0 ]
