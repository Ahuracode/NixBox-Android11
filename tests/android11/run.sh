#!/bin/bash
# Android 11 compatibility test suite for NixBox CLI, over adb. For a phone (the Galaxy A31) or an emulator.
#   ADB="adb -s SERIAL" APK=NixBox-CLI-A31-debug.apk [ROOTFS=rootfs-cli.tar.zst] [OUT=dir] tests/android11/run.sh
#   ROOTFS   pushes the root file system instead of downloading it from GitHub (offline, or before a release exists)
#   NET=0    skip internet tests; FULL=1 also install python and gcc and compile C (about 250 MB)
#   EMULATOR=1  label the results "emulator"; on an x86_64 image the ARM64 runtime runs under a binary translator
# Prints PASS/FAIL/SKIP per check and writes OUT/results.txt, OUT/logcat.txt, OUT/screen-*.png. Exit code: number of FAILs.
# It uses run-as, which works only with the debuggable APK (NixBox-CLI-A31-debug.apk, 0.3.0+; the normal APK is not debuggable). run-as runs in the app's own SELinux domain and
# user, so the in-Linux checks run with the same rights as the app itself.
set -uo pipefail
ADB=${ADB:-adb}; APK=${APK:?set APK=path/to/NixBox-CLI-A31.apk}; O=${OUT:-android11-results}; PKG=org.nixbox.cli.a31; ACT=$PKG/org.nixbox.Main
mkdir -p "$O"; : > "$O/results.txt"
KIND=phone; [ -n "${EMULATOR:-}" ] && KIND=emulator
fails=0
res() { echo "$1 [$KIND] $2" | tee -a "$O/results.txt"; [ "$1" = FAIL ] && fails=$((fails + 1)); return 0; }
sh_() { $ADB shell "$@" 2>&1 | tr -d '\r'; }
ras() { $ADB shell "run-as $PKG sh -c '$1'" 2>&1 | tr -d '\r'; }
ready() { for i in $(seq ${1:-120}); do [ "$(ras 'test -e r/run/nixbox/ready && echo y')" = y ] && return 0; sleep 1; done; return 1; }
shot() { $ADB exec-out screencap -p > "$O/screen-$1.png" 2>/dev/null; }

$ADB wait-for-device
info="$(sh_ getprop ro.product.model) / Android $(sh_ getprop ro.build.version.release) (API $(sh_ getprop ro.build.version.sdk)) / kernel $(sh_ uname -r) / abi $(sh_ getprop ro.product.cpu.abilist) / soc $(sh_ getprop ro.board.platform)"
echo "device: $info" | tee -a "$O/results.txt"
[ "$(sh_ getprop ro.build.version.sdk)" = 30 ] || echo "NOTE: this device is not API 30; results are for API $(sh_ getprop ro.build.version.sdk)" | tee -a "$O/results.txt"

# 1 install
$ADB uninstall $PKG >/dev/null 2>&1
out=$($ADB install -r -g "$APK" 2>&1); echo "$out" | grep -q Success && res PASS "APK install" || { res FAIL "APK install: $out"; exit 1; }
d=$(sh_ dumpsys package $PKG)
echo "$d" | grep -q "minSdk=30" && res PASS "minSdk 30 (Android 11)" || res FAIL "minSdk: $(echo "$d" | grep -o 'minSdk=[0-9]*')"
LIB=$(echo "$d" | sed -n 's/.*legacyNativeLibraryDir=//p' | head -1)/arm64
[ -n "$(sh_ ls $LIB/libnixbox.so 2>/dev/null)" ] && res PASS "native runtime extracted ($LIB)" || res FAIL "native libs not in $LIB: $(sh_ ls $LIB)"
sh_ pm list packages | grep -q "^package:org.nixbox$" && res PASS "installs beside upstream NixBox (org.nixbox present too)" || res SKIP "upstream NixBox not installed: side-by-side not checked"

# 2 the root file system: pushed (ROOTFS=) or downloaded by the app from the releases of Ahuracode/NixBox-CLI-A31
if [ -n "${ROOTFS:-}" ]; then
    $ADB push "$ROOTFS" /data/local/tmp/nb-rootfs.tar.zst >/dev/null && ras 'mkdir -p files && cat /data/local/tmp/nb-rootfs.tar.zst > files/rootfs.tar.zst' && sh_ rm /data/local/tmp/nb-rootfs.tar.zst
    res PASS "rootfs pushed ($(stat -c %s "$ROOTFS") bytes)"
fi

# 3 start: the app unpacks, starts init, opens the terminal by itself
$ADB logcat -c; t0=$(date +%s)
sh_ am start -W -n $ACT >/dev/null
if ready 900; then res PASS "first start: Linux ready in $(( $(date +%s) - t0 )) s (unpack included)"; else res FAIL "Linux not ready after 900 s"; fi
sleep 3; shot first-start
ras 'cat files/compat.txt' > "$O/compat.txt"; grep -q FAIL "$O/compat.txt" && res FAIL "runtime compatibility checks: $(grep FAIL "$O/compat.txt" | tr '\n' ' ')" || res PASS "runtime compatibility checks ($(grep -c . "$O/compat.txt") lines, see compat.txt)"

# 4 the in-Linux suite, run with the app's own user and SELinux domain
ROOT=/data/data/$PKG/r
suite=$($ADB shell "run-as $PKG env -i HOME=/home/nixbox USER=nixbox LOGNAME=nixbox SHELL=/bin/bash TERM=xterm-256color LANG=en_US.UTF-8 PATH=/usr/local/sbin:/usr/local/bin:/usr/bin NET=${NET:-1} FULL=${FULL:-0} $LIB/libnixbox.so $ROOT 1000 /home/nixbox /bin/bash --login /usr/lib/nixbox/tests/cli-suite.sh" 2>&1 | tr -d '\r')
echo "$suite" | grep -E '^(PASS|FAIL|SKIP)' | while read -r r n; do echo "$r [$KIND] linux: $n"; done | tee -a "$O/results.txt"
n=$(echo "$suite" | grep -c '^FAIL'); fails=$((fails + n)); echo "$suite" | grep -q '^suite:' || res FAIL "suite did not finish: $(echo "$suite" | tail -5 | tr '\n' ' ')"

# 5 typing into the terminal reaches the shell (the soft keyboard path: commitText)
sh_ input tap 500 900 >/dev/null; sleep 1
sh_ input text "echo%sTYPED-\$((40+2))%s>~/typed.txt" >/dev/null; sh_ input keyevent 66 >/dev/null; sleep 2
[ "$(ras 'cat r/home/nixbox/typed.txt' | tr -d ' ')" = TYPED-42 ] && res PASS "typed command ran in the terminal" || res FAIL "typed command: $(ras 'cat r/home/nixbox/typed.txt')"
shot typed

# 5b the bridge to Android, from the terminal (the app is on screen, so Android lets it read the clipboard)
sh_ "input text 'nixbox-bridge%sping>~/ping.txt;echo%sNB-CLIP|clip-copy;clip-paste>~/clip.txt;battery>~/bat.txt'" >/dev/null; sh_ input keyevent 66 >/dev/null; sleep 4
[ "$(ras 'cat r/home/nixbox/ping.txt')" = pong ] && res PASS "bridge: Linux reaches the app" || res FAIL "bridge ping: $(ras 'cat r/home/nixbox/ping.txt')"
[ "$(ras 'cat r/home/nixbox/clip.txt')" = NB-CLIP ] && res PASS "bridge: clip-copy and clip-paste through Android's clipboard" || res FAIL "bridge clipboard: $(ras 'cat r/home/nixbox/clip.txt')"
ras 'cat r/home/nixbox/bat.txt' | grep -q '^percent:' && res PASS "bridge: battery" || res FAIL "bridge battery: $(ras 'cat r/home/nixbox/bat.txt')"

# 6 app restart: the home folder stays
sh_ am force-stop $PKG; sleep 2; sh_ am start -W -n $ACT >/dev/null
ready 120 && res PASS "app restart: Linux ready again" || res FAIL "app restart"
[ -n "$(ras 'cat r/home/nixbox/.nixbox-suite-marker')" ] && res PASS "persistent file system across restart" || res FAIL "marker lost after restart"

# 7 runtime kill and recovery: the init is killed, the app's service starts it again
p=$(ras 'cat r/run/nixbox/init.pid'); ras "kill -9 $p"; sleep 3
ready 60 && [ "$(ras 'cat r/run/nixbox/init.pid')" != "$p" ] && res PASS "init killed (kill -9): restarted by the app" || res FAIL "init not restarted after kill -9"
# the whole app process is killed (as Android does under memory pressure)
ap=$(sh_ pidof $PKG); [ -n "$ap" ] && ras "kill -9 $ap"; sleep 3; sh_ am start -W -n $ACT >/dev/null
ready 120 && res PASS "app process killed: Linux recovers on the next start" || res FAIL "no recovery after the app process was killed"
shot recovered

# 8 shut down from the app ends every process of Linux
sh_ am startservice -n $PKG/org.nixbox.Box -a stop >/dev/null 2>&1; sleep 4
left=$(sh_ "ps -A -o USER,NAME" | grep -c "$(ras 'id -un')" || true)
[ "${left:-0}" -le 1 ] && res PASS "shut down ends Linux's processes" || res FAIL "processes left after shut down: $left"

$ADB logcat -d -s nixbox:* AndroidRuntime:E libc:F DEBUG:F > "$O/logcat.txt" 2>&1
grep -q "FATAL EXCEPTION" "$O/logcat.txt" && res FAIL "app crashed (see logcat.txt)" || res PASS "no crash of the app in logcat"
echo "android11 [$KIND]: $fails failed" | tee -a "$O/results.txt"
exit $fails
