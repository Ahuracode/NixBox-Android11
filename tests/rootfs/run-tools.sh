#!/bin/bash
# tests/rootfs/run-tools.sh: the Linux side of NixBox CLI's own commands, on any Linux with bash, python3, curl and base64:
#   bridge    nixbox-bridge and clip-copy, clip-paste, open, share, notify, battery against a stand-in of the app's bridge (same protocol)
#   mirror    pkg mirror: times mirrors, puts the fastest first, keeps the others commented out, reset
#   proxy     pkg proxy: writes and removes the proxy settings
set -uo pipefail
H=$(cd "$(dirname "$0")/../.." && pwd); B=$H/rootfs/files/usr/bin; T=$(mktemp -d); trap 'kill $(jobs -p) 2>/dev/null; rm -rf "$T"' EXIT
pass=0; fail=0; ok() { echo "PASS $1"; pass=$((pass + 1)); }; bad() { echo "FAIL $1: $2"; fail=$((fail + 1)); }
export PATH="$B:$PATH"

# ---- a stand-in of Bridge.java: same lines in and out; copy/paste keep a clipboard, the rest answer what they were asked
cat > "$T/bridge.py" <<'PY'
import base64, socketserver, sys
secret, clip = sys.argv[2], [""]
class H(socketserver.StreamRequestHandler):
    def handle(self):
        w = self.rfile.readline().decode().strip().split(" ")
        if len(w) < 2 or w[0] != secret: self.wfile.write(b"ERR not allowed\n"); return
        a = ["" if x == "-" else base64.b64decode(x).decode() for x in w[2:]]
        ok = lambda s: self.wfile.write(b"OK " + base64.b64encode(s.encode()) + b"\n")
        if w[1] == "copy": clip[0] = a[0] if a else ""; ok("")
        elif w[1] == "paste": ok(clip[0])
        elif w[1] in ("open", "share", "notify"): ok("|".join([w[1]] + a))
        elif w[1] == "battery": ok("percent: 80\nstatus: charging\n")
        elif w[1] == "nosuch": self.wfile.write(b"ERR unknown command " + w[1].encode() + b"\n")
        else: ok("|".join([w[1]] + a))     # every other call: what it was asked, so the tests see how termux-* passed its options
socketserver.TCPServer.allow_reuse_address = True
s = socketserver.ThreadingTCPServer(("127.0.0.1", 0), H); open(sys.argv[1], "w").write("%d %s\n" % (s.server_address[1], secret)); s.serve_forever()
PY
export NIXBOX_BRIDGE_FILE=$T/bridge; python3 "$T/bridge.py" "$NIXBOX_BRIDGE_FILE" s3cret & for i in $(seq 50); do [ -s "$NIXBOX_BRIDGE_FILE" ] && break; sleep 0.1; done
text=$'Salam — سلام دنیا\nline two\twith tab  '
printf '%s' "$text" | clip-copy && got=$(clip-paste; printf x) && [ "${got%x}" = "$text" ] && ok "bridge: clip-copy | clip-paste keeps Unicode, tabs, new lines, spaces" || bad "bridge clip" "got '${got%x}'"
clip-copy "" && [ -z "$(clip-paste)" ] && ok "bridge: an empty clipboard" || bad "bridge empty" "$(clip-paste)"
[ "$(open https://example.com/a?b=1)" = "open|https://example.com/a?b=1|$PWD" ] && ok "bridge: open passes the link and the folder" || bad "bridge open" "$(open https://example.com/a?b=1)"
[ "$(notify 'Build done' 'make: 0 errors' 7)" = "notify|Build done|make: 0 errors|7" ] && ok "bridge: notify with title, text, id" || bad "bridge notify" "$(notify 'Build done' 'make: 0 errors' 7)"
battery | grep -q '^percent: 80' && ok "bridge: battery" || bad "bridge battery" "$(battery 2>&1)"
out=$(nixbox-bridge nosuch 2>&1); [ $? = 1 ] && [[ $out == *"unknown command"* ]] && ok "bridge: an error of the app is an error (exit 1)" || bad "bridge error" "$out"
cp "$NIXBOX_BRIDGE_FILE" "$T/good"; read -r port _ < "$T/good"; echo "$port wrong" > "$NIXBOX_BRIDGE_FILE"
out=$(clip-paste 2>&1); [ $? = 1 ] && [[ $out == *"not allowed"* ]] && ok "bridge: a wrong secret is refused" || bad "bridge secret" "$out"
cp "$T/good" "$NIXBOX_BRIDGE_FILE"; NIXBOX_BRIDGE_FILE=$T/none clip-paste 2>/dev/null; [ $? = 3 ] && ok "bridge: without the app, exit 3 and a message" || bad "bridge missing" "exit $?"
big=$(head -c 300000 /dev/urandom | base64 -w0); printf "%s" "$big" | clip-copy && [ "$(clip-paste)" = "$big" ] && ok "bridge: 400 KB through the clipboard" || bad "bridge big" "lost"

# ---- termux-* (Termux:API names): options to bridge calls
L="$T/termux-bin"; mkdir -p "$L"; cp "$H/rootfs/files/usr/lib/nixbox/termux-api" "$L/"; for f in "$B"/termux-*; do ln -s termux-api "$L/${f##*/}"; done
api() { local want=$1; shift; local got; got=$("$@" 2>&1); [ "$got" = "$want" ] && ok "api: ${*:0:3}" || bad "api: $*" "got '$got', want '$want'"; }
cd "$T"; P="$L"
api "vibrate|300|1" "$P/termux-vibrate" -d 300 -f
api "vibrate|1000|0" "$P/termux-vibrate"
api "location|network|once" "$P/termux-location" -p network
api "location|gps|last" "$P/termux-location" -r last
api "tts|سلام دنیا|fa|1|1.2||NOTIFICATION" "$P/termux-tts-speak" -l fa -r 1.2 سلام دنیا
got=$(echo "from stdin" | "$P/termux-toast" -s); [ "$got" = "toast|from stdin|1" ] && ok "api: termux-toast reads stdin" || bad "api toast stdin" "$got"
api "dialog|confirm|Delete?|Really delete it?|" "$P/termux-dialog" confirm -t Delete? -i "Really delete it?"
api "dialog|radio|Pick|-|a,b,c" "$P/termux-dialog" radio -t Pick -i - -v a,b,c
api "notify|Build|done: 0 errors|7" "$P/termux-notification" --title=Build -c "done: 0 errors" -i 7
api "volume|music|5" "$P/termux-volume" music 5
api "sensor|accel,light|3|200" "$P/termux-sensor" -s accel,light -n 3 -d 200
mkdir -p "$T/pics"; : > "$T/pics/a.jpg"; (cd "$T/pics" && api "media-scan|$T/pics/a.jpg" "$P/termux-media-scan" a.jpg)
api "torch|on" "$P/termux-torch" on
"$P/termux-torch" bright >/dev/null 2>&1; [ $? = 2 ] && ok "api: a wrong argument is exit 2" || bad "api usage" "exit $?"
"$P/termux-battery-status" | python3 -c 'import json,sys; d=json.load(sys.stdin); assert d["percent"]==80 and d["status"]=="charging"' && ok "api: termux-battery-status is JSON" || bad "api battery" "$("$P/termux-battery-status")"
cd - >/dev/null

# ---- pkg mirror against three local "mirrors": fast, slow, missing
mkdir -p "$T/m/fast/aarch64/core" "$T/m/slow/aarch64/core"; echo db > "$T/m/fast/aarch64/core/core.db"; echo db > "$T/m/slow/aarch64/core/core.db"
cat > "$T/srv.py" <<'PY'
import http.server, os, sys, time
class H(http.server.SimpleHTTPRequestHandler):
    def do_GET(self):
        if self.path.startswith("/slow/"): time.sleep(1.0)
        return super().do_GET()
    def log_message(self, *a): pass
os.chdir(sys.argv[1]); s = http.server.ThreadingHTTPServer(("127.0.0.1", 0), H); open(sys.argv[2], "w").write(str(s.server_address[1])); s.serve_forever()
PY
python3 "$T/srv.py" "$T/m" "$T/port" & for i in $(seq 50); do [ -s "$T/port" ] && break; sleep 0.1; done; P=$(cat "$T/port")
printf '# test list\n# Server = http://127.0.0.1:%s/slow/$arch/$repo\nServer = http://127.0.0.1:%s/gone/$arch/$repo\nServer = http://127.0.0.1:%s/fast/$arch/$repo\n' "$P" "$P" "$P" > "$T/mirrorlist"
export PKG_MIRRORLIST=$T/mirrorlist HOME=$T/home; mkdir -p "$HOME"
pkg mirror > "$T/mo" 2>&1; first=$(grep -m1 '^Server' "$T/mirrorlist")
[ "$first" = "Server = http://127.0.0.1:$P/fast/\$arch/\$repo" ] && grep -q '^Server = .*/slow/' "$T/mirrorlist" && ! grep -q '^Server = .*/gone/' "$T/mirrorlist" && grep -q '^#.*Server = .*/gone/' "$T/mirrorlist" \
    && ok "mirror: fastest first, slow second, the missing one only commented" || bad "mirror" "$(cat "$T/mo" "$T/mirrorlist")"
pkg mirror reset > /dev/null && cmp -s "$T/mirrorlist" "$T/mirrorlist.nixbox-default" && ok "mirror: reset gives the old list back" || bad "mirror reset" "differs"

# ---- pkg proxy
export PKG_PROXY_FILE=$T/proxy.sh
pkg proxy socks5h://127.0.0.1:1080 > /dev/null && ( . "$PKG_PROXY_FILE"; [ "$https_proxy" = socks5h://127.0.0.1:1080 ] && [ "$all_proxy" = socks5h://127.0.0.1:1080 ] ) && [ "$(git config --global http.proxy)" = socks5h://127.0.0.1:1080 ] \
    && ok "proxy: set for curl, pacman and git" || bad "proxy set" "$(cat "$PKG_PROXY_FILE" 2>&1)"
pkg proxy 'http://x; rm -rf /' > /dev/null 2>&1; [ $? = 2 ] && ok "proxy: refuses what is not a proxy address" || bad "proxy check" "accepted"
pkg proxy off > /dev/null && [ ! -e "$PKG_PROXY_FILE" ] && [ -z "$(git config --global http.proxy)" ] && ok "proxy: off removes it" || bad "proxy off" "still there"

echo "tools: $pass passed, $fail failed"; [ $fail = 0 ]
