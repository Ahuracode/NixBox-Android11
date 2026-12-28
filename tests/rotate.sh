#!/bin/bash
# Turns the phone and checks that the X screen, not only its mode, takes the new size. Puts the rotation setting back.
: "${ADB:?set ADB}"; here=$(dirname "$0"); auto=$($ADB shell settings get system accelerometer_rotation | tr -d '\r'); was=$($ADB shell settings get system user_rotation | tr -d '\r')
back() { if [ "$auto" = 1 ]; then $ADB shell wm user-rotation free; else $ADB shell wm user-rotation lock "$was"; fi; }; trap back EXIT
for t in 0:1080x2400 1:2400x1080 0:1080x2400; do
    $ADB shell wm user-rotation lock "${t%%:*}"; sleep 2; got=$("$here/ssh.sh" 'DISPLAY=:0 xdpyinfo' | sed -n 's/.*dimensions: *\([0-9x]*\).*/\1/p')
    if [ "$got" = "${t#*:}" ]; then echo "PASS rotation $got"; else echo "FAIL rotation: got '$got', want '${t#*:}'"; fi
done
