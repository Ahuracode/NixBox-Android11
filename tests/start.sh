#!/bin/bash
# Installs the APK, starts it, waits for the desktop: tests/start.sh OUTDIR
: "${ADB:?set ADB}"; O=${1:-/tmp}; W=${NIX_WORK:-$HOME/nixbox-work}
[ -n "$NOINSTALL" ] || $ADB install -r -g "$W/out/NixBox.apk" 2>&1 | grep -E 'Success|Fail'
$ADB shell 'am force-stop --user 0 org.nixbox; logcat -c; am start --user 0 -n org.nixbox/.Main >/dev/null'
for i in $(seq 20); do sleep 1.5; $ADB shell 'logcat -d -s nixbox:*' > $O/log.txt; grep -qE 'Could not|ended|X connected' $O/log.txt && break; done; sleep ${SETTLE:-6}
$ADB shell 'logcat -d -s nixbox:* AndroidRuntime:E libc:F' | grep -vE '%$' | tail -${LINES_:-25}
$ADB exec-out screencap -p > $O/p1.png; ffmpeg -loglevel error -y -i $O/p1.png -vf scale=540:-1 $O/p1s.png
