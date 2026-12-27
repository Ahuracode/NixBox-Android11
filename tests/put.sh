#!/bin/bash
# Puts files into the root of the installed app without sending the whole archive: tests/put.sh DIR (default: our own files)
: "${ADB:?set ADB}"; D=${1:-$(dirname "$0")/../rootfs/files}; t=/data/local/tmp/nixbox-put.tgz; f=$(mktemp)
tar -C "$D" --owner=0 --group=0 -czf "$f" .; $ADB push "$f" $t >/dev/null 2>&1; $ADB shell "chmod 644 $t; run-as org.nixbox sh -c 'cd r && tar xzf $t'; rm $t"; rm -f "$f"
