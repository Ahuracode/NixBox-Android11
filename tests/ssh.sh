#!/bin/bash
# Runs a command in the phone's Linux as nixbox: tests/ssh.sh 'command'. Needs ADB="adb -s SERIAL".
: "${ADB:?set ADB, for example ADB=\"adb -s SERIAL\"}"; P=${PORT:-18022}
$ADB forward --list | grep -q "tcp:$P " || $ADB forward tcp:$P tcp:8022 >/dev/null
ask=$(mktemp); printf '#!/bin/sh\necho nixbox\n' > "$ask"; chmod +x "$ask"; trap 'rm -f "$ask"' EXIT
SSH_ASKPASS=$ask SSH_ASKPASS_REQUIRE=force ssh -p $P -o StrictHostKeyChecking=no -o UserKnownHostsFile=/dev/null -o LogLevel=ERROR -o ConnectTimeout=15 -o PubkeyAuthentication=no nixbox@127.0.0.1 "$@"
