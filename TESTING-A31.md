# Testing NixBox CLI on the Samsung Galaxy A31

Nobody has run this edition on a Galaxy A31 yet. This checklist turns "should work" into results. Please record each line as
PASS / FAIL / NOT RUN, with the text of any error, and open an issue with the results.

## 0. Prepare

- [ ] Phone: Settings → About phone → Software information: note **model** (SM-A315F/…), **Android version** (11), **One UI**,
      **kernel version** (4.14.186…), **build number**.
- [ ] Developer options → **USB debugging** on. On a computer: `adb devices` lists the phone.
- [ ] Free storage ≥ 1 GB.
- [ ] Download `NixBox-CLI-A31.apk` and `rootfs-cli.tar.zst` from the newest release.

## 1. Automatic suite (about 10–20 minutes)

From a clone of this repository, with the phone connected:

    ADB="adb -s SERIAL" APK=NixBox-CLI-A31.apk ROOTFS=rootfs-cli.tar.zst OUT=a31-results tests/android11/run.sh
    # add FULL=1 to also install python and gcc and compile C (downloads about 250 MB); NET=0 without internet

It installs the APK, starts the app, waits for Linux, runs the in-Linux suite with the app's own user and SELinux domain (run-as),
types a command into the terminal, restarts the app, kills the init and the app process and checks the recovery, and shuts down.
Send `a31-results/` (results.txt, compat.txt, logcat.txt, screen-*.png).

- [ ] `results.txt` last line: `android11 [phone]: 0 failed`
- [ ] Without `ROOTFS=` once, on Wi-Fi: the app downloads Linux from this repository's release by itself.

## 2. By hand, on the phone

Start
- [ ] The app opens straight into the terminal; banner shows `Device: SM-A315F (Samsung Galaxy A31)`, `CPU: MediaTek Helio P65 (MT6768), 8 cores: 2 x … GHz + 6 x … GHz`, `Architecture: aarch64`, `Android: 11 (API 30)`, `Kernel: 4.14.…`, `GPU: Disabled`, then `Initializing Linux...`, `Starting shell...`.
- [ ] Prompt is `nixbox@galaxy-a31:~$`. Time from opening to prompt on the first start: ____ s; on later starts: ____ s.
- [ ] ⋮ → Compatibility report: every line OK or NOTE (copy it here).
- [ ] The notification "Linux is running" is there (Android 11 asks no permission for it).

Terminal
- [ ] Tap opens Samsung Keyboard; letters, digits, Enter, Backspace work. Also with Gboard.
- [ ] Extra keys: ESC, TAB (completion), CTRL+C stops `sleep 100`, CTRL+D logs out, ALT, arrows (history), `-`, `/`, `|`.
- [ ] Pinch zoom changes the font size; rotating the phone keeps the session and reflows.
- [ ] `+` opens a second session; switching tabs keeps both; long press closes one. `nano`, `vi`, `htop`, `less /etc/os-release` draw correctly.
- [ ] Long press selects text; Copy / Paste (⋮ → Paste) work.
- [ ] Persian: switch the keyboard to Persian, type `echo سلام > ~/fa.txt; cat ~/fa.txt; ls`. Letters arrive (they are shown unshaped, left to right: known limit).
- [ ] `LANG=fa_IR.UTF-8 date`

Linux
- [ ] `uname -a` shows the real 4.14 kernel and aarch64; `cat /proc/cpuinfo | head`; `nproc` = 8; `free -m`.
- [ ] `ping -c 3 1.1.1.1` (may be refused: note the error), `curl -I https://archlinux.org`, `getent hosts github.com`.
- [ ] Switch Wi-Fi ↔ mobile data, then `cat /etc/resolv.conf` (DNS of the new network) and `curl -I https://github.com` again.
- [ ] `pkg i python` → `python3 -c 'print("سلام")'`; time: ____ s.
- [ ] `pkg i gcc` → compile and run a hello world; time: ____ s.
- [ ] `nbsv start sshd`; from the computer: `adb forward tcp:8022 tcp:8022; ssh -p 8022 nixbox@localhost` (password `nixbox`).
- [ ] `nbsv run counter -- sh -c 'while sleep 1; do date; done'`, leave the app (Home), wait 10 minutes, come back: `nbsv log counter` has no gap. Then with the screen off for 30 minutes.
- [ ] `sudo pacman -Syu` (optional; report errors).
- [ ] ⋮ → Allow phone storage, then `ls ~/Android`.
- [ ] ⋮ → Storage used: copy the numbers here (they are measured on the phone).

Robustness
- [ ] Recent apps → swipe the app away: does Linux keep running (notification stays)? Open again: sessions?
- [ ] Settings → Apps → NixBox CLI → Force stop, open again: home folder kept (`ls ~`).
- [ ] Reboot the phone, open the app: Linux starts, files kept.
- [ ] Run something heavy (`pkg i clang`, or `yes > /dev/null & yes > /dev/null &` for a minute): phone warm? app killed?
- [ ] Battery: Settings → Battery → usage of NixBox CLI after an hour idle with Linux running: ____ %.
- [ ] Notification → Shut down: all Linux processes end (`adb shell ps -A | grep u0_a` shows none of the app's).

Memory and speed (only real numbers, please)
- [ ] `free -m` right after start; `ps -eo rss,comm` (RSS of bash, init).
- [ ] `time (seq 1000000 | sort -n | tail -1)`; `time python3 -c 'sum(range(10**7))'` (after pkg i python).

## 3. If it does not start

Send:
- `adb logcat -d -s nixbox:* AndroidRuntime:E libc:F DEBUG:F > logcat.txt`
- `adb shell run-as org.nixbox.cli.a31 cat files/compat.txt`
- `adb shell run-as org.nixbox.cli.a31 cat r/var/log/nixbox/init.log`
- For a system-call problem: `adb shell run-as org.nixbox.cli.a31 touch r/debug`, start the app again (every exec and every unknown
  system call is logged to logcat), then `adb shell run-as org.nixbox.cli.a31 rm r/debug`.
- The text on the screen (screenshot).
