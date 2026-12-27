#!/bin/bash
# OpenGL and Vulkan in windows, with their frame rates and the CPU they use: tests/ssh.sh 'bash -l' < tests/gpu.sh
export DISPLAY=:0; bad=0; ok() { if [ "$1" = 0 ]; then echo "PASS $2"; else echo "FAIL $2"; bad=1; fi; }
a=$(glxinfo -B 2>&1); echo "$a" | grep -E 'direct rendering|OpenGL renderer|OpenGL core profile version' ; echo "$a" | grep -q 'renderer.*Turnip'; ok $? "OpenGL through zink on Turnip"; echo "$a" | grep -q 'DRI3 not'; [ $? = 1 ]; ok $? "DRI3"
eglinfo -B -p x11 2>/dev/null | grep -m1 'renderer.*Turnip'; ok $? "EGL"
vkcube --c 300 > /tmp/vk.txt 2>&1; r=$?; tail -2 /tmp/vk.txt; ok $r "vkcube shows 300 frames"
cpu() { awk '{s+=$14+$15}END{print s}' /proc/$1/stat; }
glxgears > /tmp/gears.txt 2>&1 & p=$!; sleep 3; c=$(cpu $p); sleep 6; c=$(( ($(cpu $p) - c) * 100 / 600 )); kill $p; tail -1 /tmp/gears.txt; echo "glxgears uses $c% of one CPU"; grep -q FPS /tmp/gears.txt; ok $? "glxgears"
exit $bad
