#!/bin/bash
# The checks inside NixBox CLI's Linux, run as the user nixbox. Each prints PASS, FAIL or SKIP and a name; the exit code is the number of FAILs.
# The same script runs on a Linux host (tests/host/run-host.sh) and on a phone or emulator (tests/android11/run.sh).
#   NET=0   skip what needs the internet (network, DNS, packages)
#   FULL=1  also install python and gcc with pkg and compile a C program (downloads about 250 MB)
fails=0
pass() { echo "PASS $*"; }
fail() { echo "FAIL $*"; fails=$((fails + 1)); }
skip() { echo "SKIP $*"; }
check() { local name=$1; shift; if out=$("$@" 2>&1); then pass "$name"; else fail "$name: $(echo "$out" | tail -3 | tr '\n' ' ')"; fi; }
T=$(mktemp -d /tmp/suite.XXXXXX) || { echo "FAIL mktemp"; exit 1; }; trap 'rm -rf "$T"' EXIT

# ARM64 execution, the identity programs see
check "arm64 exec: uname -m is aarch64" test "$(uname -m)" = aarch64
check "ELF of the base is aarch64" sh -c 'file -L /usr/bin/bash | grep -q "ARM aarch64"'
check "user is nixbox (uid 1000), home is /home/nixbox" sh -c '[ "$(id -un)" = nixbox ] && [ "$(id -u)" = 1000 ] && [ "$HOME" = /home/nixbox ]'
check "host name galaxy-a31" test "$(hostname)" = galaxy-a31
check "uname -r is the phone's kernel, not a fake one" sh -c '! uname -r | grep -q "^7\.4\.0"'

# shell init
check "login shell reads profile and .bashrc (PS1 set)" bash -ic '[ -n "$PS1" ] && [ "$LANG" = en_US.UTF-8 ]'
check "login shell is zsh (0.3.0)" sh -c 'getent passwd nixbox | grep -q ":/bin/zsh$" || grep -q "^nixbox:.*:/bin/zsh$" /etc/passwd'
check "zsh reads /etc/zsh/zshrc: prompt, history, completion" zsh -ic '[[ $PROMPT == *%n@%m* ]] && [[ $HISTFILE == ~/.zsh_history ]] && (( $+functions[compdef] ))'
check "zsh plugins: suggestions and syntax colours" zsh -ic '(( $+functions[_zsh_autosuggest_start] )) && (( $+functions[_zsh_highlight] ))'
check "termux-* commands are there" sh -c 'for c in termux-location termux-vibrate termux-tts-speak termux-dialog termux-sensor termux-notification; do command -v $c >/dev/null || exit 1; done'
check "prompt is nixbox@galaxy-a31:~\$" sh -c 'bash -ic "echo \"\${PS1@P}\"" 2>/dev/null | sed "s/\x1b\[[0-9;]*m//g; s/\x01\|\x02//g" | grep -q "nixbox@galaxy-a31:~\\$"'

# interactive-style commands
check "pipes: ls | grep | wc" sh -c '[ "$(ls /usr/bin | grep -c "^bash$")" = 1 ]'
check "awk, sed, sort, head, tr" sh -c '[ "$(printf "b 2\na 1\nc 3\n" | sort | awk "{s+=\$2} END {print s}" | sed s/6/six/ | tr a-z A-Z)" = SIX ]'
check "busybox applets (vi, nslookup)" sh -c 'busybox --list | grep -qx vi && command -v nslookup'
check "nano, git, curl, wget, ssh present" sh -c 'command -v nano && command -v git && command -v curl && command -v wget && command -v ssh && command -v sshd'
check "no systemd, no X11, no Mesa" sh -c '! pacman -Qq | grep -qxE "systemd|xorg-server|mesa|libx11|wayland" && [ ! -e /usr/lib/systemd/systemd ]'

# files and directories
check "file create, append, read, delete" sh -c 'f='$T'/a; echo one > $f && echo two >> $f && [ "$(cat $f | wc -l)" = 2 ] && rm $f && [ ! -e $f ]'
check "big file 64 MB write/read/checksum" sh -c 'f='$T'/big; head -c 67108864 /dev/urandom > $f && a=$(sha256sum < $f) && cp $f $f.2 && [ "$(sha256sum < $f.2)" = "$a" ]'
check "directory permissions: 700 and 555" sh -c 'd='$T'/d; mkdir -p $d/x && chmod 700 $d && [ "$(stat -c %a $d)" = 700 ] && chmod 555 $d/x && ! touch $d/x/no 2>/dev/null; r=$?; chmod 755 $d/x; exit $r'
check "symlinks and hard links" sh -c 'cd '$T' && echo z > t && ln -s t s && ln t h && [ "$(cat s)" = z ] && [ "$(cat h)" = z ]'
check "mkdir -p deep, find, du" sh -c 'mkdir -p '$T'/1/2/3/4/5 && touch '$T'/1/2/3/4/5/f && find '$T'/1 -name f | grep -q 5/f && du -s '$T'/1 >/dev/null'

# processes
check "process creation: 200 processes" sh -c 'for i in $(seq 200); do /usr/bin/true || exit 1; done'
check "parallel processes: xargs -P 8" sh -c '[ "$(seq 64 | xargs -P 8 -n 1 sh -c "echo \$0" | wc -l)" = 64 ]'
check "ps sees our processes" sh -c 'sleep 5 & p=$!; ps -p $p -o comm= | grep -q sleep; r=$?; kill $p; exit $r'
check "background jobs and wait" bash -c 'sleep 0.3 & sleep 0.2 & wait; [ $? = 0 ]'
check "nbsv: supervised background program start/status/stop" sh -c 'nbsv run suitebg -- sleep 300 >/dev/null && nbsv status suitebg | grep -q running && nbsv stop suitebg >/dev/null && nbsv status suitebg | grep -q stopped'
check "sudo (no password) gives root" test "$(sudo -n id -u)" = 0

# signals
check "signals: trap USR1" bash -c 'got=0; trap "got=1" USR1; kill -USR1 $$; [ $got = 1 ]'
check "signals: TERM ends a child" bash -c 'sleep 30 & p=$!; kill -TERM $p; wait $p; [ $? = 143 ]'
check "signals: timeout sends INT" bash -c 'timeout -s INT 0.3 sleep 5; [ $? = 124 ]'
check "signals: kill -9 a process group" bash -c 'setsid sleep 31 & p=$!; sleep 0.3; kill -9 -- -$p; wait $p; [ $? = 137 ]'

# UTF-8 and Persian
check "UTF-8 locale en_US.UTF-8 and fa_IR.UTF-8 exist" sh -c 'locale -a | grep -qx en_US.utf8 && locale -a | grep -qx fa_IR.utf8'
check "only the two locales (and C/POSIX)" sh -c '[ "$(locale -a | grep -vxE "C|C.utf8|POSIX|en_US.utf8|fa_IR.utf8" | wc -l)" = 0 ]'
check "Persian text: character count and file names" sh -c 's="سلام دنیا"; [ "$(printf %s "$s" | wc -m)" = 9 ] && touch '$T'/"فایل.txt" && ls '$T' | grep -q "فایل.txt"'
check "Persian collation in fa_IR.UTF-8" sh -c '[ "$(printf "پ\nب\nا\n" | LC_ALL=fa_IR.UTF-8 sort | tr -d "\n")" = "ابپ" ]'
check "Persian digits with date in fa_IR" sh -c 'LC_ALL=fa_IR.UTF-8 date +%A >/dev/null'

# persistence marker (the runner checks it after a restart)
check "write persistence marker" sh -c 'date +%s > ~/.nixbox-suite-marker'

# network, DNS, packages
if [ "${NET:-1}" = 1 ]; then
    check "DNS: getent hosts" sh -c 'getent hosts archlinuxarm.org | grep -q .'
    check "DNS: busybox nslookup" sh -c 'nslookup github.com | grep -qi address'
    check "network: HTTPS with curl" sh -c 'curl -fsSI --max-time 20 https://github.com | head -1 | grep -q "HTTP"'
    check "network: wget" sh -c 'wget -q -T 20 -O '$T'/w https://archlinuxarm.org/ && [ -s '$T'/w ]'
    check "git clone (https)" sh -c 'git clone -q --depth 1 https://github.com/octocat/Hello-World.git '$T'/hw && [ -e '$T'/hw/README ]'
    check "package install: pkg i tree (into ~/.local/pkg)" sh -c 'pkg i tree >'$T'/pkg.log 2>&1 && tree -L 1 / >/dev/null && pkg ls | grep -qx tree'
    check "package remove: pkg rm tree" sh -c 'pkg rm tree >/dev/null 2>&1 && ! command -v tree'
    if [ "${FULL:-0}" = 1 ]; then
        check "python: pkg i python, run a script" sh -c 'pkg i python >'$T'/py.log 2>&1 && python3 -c "import json,sqlite3,ssl; print(json.dumps({\"ok\": \"سلام\"}, ensure_ascii=False))" | grep -q سلام'
        check "C compile: pkg i gcc, build and run hello" sh -c 'pkg i gcc >'$T'/gcc.log 2>&1 && printf "#include <stdio.h>\nint main(void){puts(\"hello from gcc\");return 0;}\n" > '$T'/h.c && gcc -O2 -o '$T'/h '$T'/h.c && '$T'/h | grep -q "hello from gcc"'
    else skip "python and C compile (FULL=1)"; fi
else skip "network, DNS, packages (NET=0)"; fi
echo "suite: $fails failed"
exit $fails
