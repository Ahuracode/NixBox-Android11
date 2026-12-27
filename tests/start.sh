#!/bin/bash
# Installs the APK, starts it, waits for the desktop: tests/start.sh OUTDIR
: "${ADB:?set ADB}"; O=${1:-/tmp}; W=${NIX_WORK:-$HOME/nixbox-work}
[ -n "$NOINSTALL" ] || $ADB install -r -g "$W/out/NixBox.apk" 2>&1 | grep -E 'Success|Fail'
# Ends the app at once if Android's screen service crashes
$ADB shell 'am force-stop --user 0 org.nixbox; logcat -c; a=$(pidof surfaceflinger); am start --user 0 -n org.nixbox/.Main >/dev/null; for i in $(seq '${SETTLE:-15}'); do sleep 1; b=$(pidof surfaceflinger); [ "$a" = "$b" ] || { am force-stop --user 0 org.nixbox; echo "FAIL surfaceflinger crashed after $i s"; exit 1; }; done; echo "PASS surfaceflinger stays"' || exit 1
$ADB shell 'logcat -d -s nixbox:* AndroidRuntime:E libc:F' | grep -v '%.$\|%$' | tail -${LINES_:-25}
$ADB exec-out screencap -p > $O/p1.png; ffmpeg -loglevel error -y -i $O/p1.png -vf scale=540:-1 $O/p1s.png
