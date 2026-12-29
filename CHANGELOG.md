# Changelog — NixBox CLI, Samsung Galaxy A31 Edition

Fork of [ecooxai/nixbox](https://github.com/ecooxai/nixbox) at 8bc044d (beta 0.2.4), with the author's permission (see NOTICE).

## 0.3.3-cli-a31 — 2026-12-29 (prerelease)

- Fix (found on a Galaxy A31): updating Linux asked for 769 MB free (download size x 7 + 200 MB) and stopped with 712 MB free. It now
  asks for what it uses: the download, Linux unpacked (from latest.json) and 120 MB, about 580 MB today.
- An update that cannot start (no network, too little storage) no longer leaves "Could not start Linux": the old Linux starts, and the
  terminal says in yellow why it was not updated.

## 0.3.2-cli-a31 — 2026-12-29 (prerelease)

- Fix (found on a Galaxy A31): the trimming of the system removed /usr/share/zsh, zsh's own function library, so every prompt said
  "vcs_info: function definition file not found" and ↑ said "up-line-or-beginning-search: function definition file not found". It is
  kept now; the rootfs build fails if an interactive zsh prints an error, and the zshrc uses each function only when zsh finds it.

## 0.3.1-cli-a31 — 2026-12-29 (prerelease)

- Fix (found on a Galaxy A31): 0.3.0's Linux had the same version as 0.2.0's (both "2026.12.29-cli"), so "Check for updates" kept the
  old Linux, and with it no termux-* commands and no zsh. Linux versions now carry the build number (2026.12.29.N-cli).
- After an update of the app, NixBox looks for a newer Linux by itself once. ⋮ > Reinstall Linux puts the newest one in place any time
  (home folder, password and SSH keys stay; a backup is made first).
- The labels of the extra keys were too big (ESC, CTRL): words are smaller than single signs now, and Settings > Size of the extra
  keys' labels sets 10 to 14.

## 0.3.0-cli-a31 — 2026-12-29 (prerelease)

What Termux keeps in five extra apps, inside NixBox, and zsh as the shell. Kept to the Galaxy A31: Android 11 (API 30) calls only.
- **Boot** (as Termux:Boot): scripts in ~/.config/nixbox/boot (or ~/.termux/boot) run after the phone starts; Settings: start Linux at boot.
- **Widget** (as Termux:Widget): the scripts of ~/.shortcuts on the home screen, one tap each; ~/.shortcuts/tasks run without a terminal
  and say how they ended in a notification. ⋮ > Script shortcut pins one script as an icon. Both carry a secret of the app.
- **Floating terminal** (as Termux:Float): its own session over other apps; move, resize, shrink, open NixBox; takes the keyboard on a tap.
- **Tasker** (as Termux:Tasker): action plugin for ~/.config/nixbox/tasker (or ~/.termux/tasker) with arguments and %variables, and
  %stdout, %stderr, %result when it waits.
- **Android API** (as Termux:API): 31 termux-* commands with Termux's options and JSON: location (Android 11's getCurrentLocation),
  sensor, tts-speak, tts-engines, vibrate, torch, camera-info, wifi-connectioninfo, wifi-scaninfo, wifi-enable, volume, brightness,
  toast, dialog (text, confirm, radio, password, number), fingerprint, telephony-deviceinfo, audio-info, download, media-scan,
  wallpaper, clipboard-get/set, notification, notification-remove, battery-status, open, open-url, share, wake-lock, wake-unlock.
- **zsh** is the login shell: completion, ↑ searches history for what is typed, suggestions, syntax colours, git branch in the prompt.
  An updated system switches once from bash; `chsh -s /bin/bash` goes back.
- From the first log of a real Galaxy A31 (thank you): the APK is no longer debuggable (the log showed a debugger retry every 2 s, which
  wakes the phone; NixBox-CLI-A31-debug.apk is for adb tests); Logs leave out Android's window and input noise and now show why Android
  ended the app before (ApplicationExitInfo: Linux had started five times in two hours) and how it treats NixBox (memory, battery
  optimization, standby bucket); at the first start NixBox asks once for the battery exemption; `pkg i` says when a package is already
  in the base system.
- Tests: tests/app/run-jvm.sh 43 (log filter, script names), tests/rootfs/run-tools.sh 28 (15 for termux-*), cli-suite zsh checks.

## 0.2.0-cli-a31 — 2026-12-29 (prerelease)

New features, then a debugging pass and tests for each. Everything is kept to what the Galaxy A31 has: ARMv8.0 code for the Helio P65
(no LSE atomics, checked by a test), only Android 11 (API 30) calls or version-guarded ones, only Linux 4.14 system calls; no GPU use.

### Android bridge (Linux commands, app side in Bridge.java and Shared.java)
- `clip-copy`, `clip-paste`: Android's clipboard (paste while NixBox is on screen: Android 10+ rule). `open`/`xdg-open URL|FILE`,
  `share FILE|TEXT`: the phone's browser or viewer and the share sheet; files go out as content:// addresses with a read grant
  (provider not exported). `notify TITLE TEXT [ID]`, `battery`. Over 127.0.0.1 with a per-start secret in /var/lib/nixbox/bridge (600).
### App
- Extra keys: PASTE key; the row is configurable in ~/.config/nixbox/keys (LABEL SEQUENCE, escapes, CTRL/ALT/PASTE/COPY/FIND).
- Keep running: partial wake lock + Wi-Fi lock (menu and notification), battery-optimization exemption and Samsung "Sleeping apps" hint.
- Logs: device, checks, the app's logcat, Linux and service logs in one view; Share and Copy.
- Settings: 5 colour themes, a font of your own (~/.config/nixbox/font.ttf), Persian/Arabic display on/off, sessions in tmux.
- Persian and Arabic: right-to-left order and joined letters in the terminal, from Termux PR #5179 (reviewed first; see NOTICE).
- Find in output (older/newer), tap a link to open it, hardware keyboard shortcuts (Ctrl+Shift+V/C/T/W/F, Ctrl+Tab, Ctrl+= / Ctrl+-);
  mouse support as in Termux. The number of tabs comes back after Android ended the app.
- Back up / restore the home folder (tar.zst, through Android's file picker); an automatic backup before Linux is replaced by an update.
- Install Linux from a file (rootfs-cli.tar.zst) instead of the download; downloads already resumed where they broke off.
### Linux
- SysV semaphores and message queues emulated (semget/semop/semtimedop/semctl, msgget/msgsnd/msgrcv/msgctl): waiting calls wait after
  the signal handler with the program's own signal mask (^C works) and run again; robust lock owners (thread ids).
- `pkg mirror` (time every mirror, fastest first), `pkg mirror reset`, `pkg proxy URL|off`. tmux in the base system.
### Debugging and tests
- Static: clang analyzer, cppcheck, javac -Xlint, shellcheck. Found and fixed: a lock owner per process instead of per thread (two
  threads of a program could both enter), `exec ... 2>/dev/null` silencing all later errors of nixbox-bridge, a 128 KB argument limit
  for clip-copy (now stdin), a proxy check that let `http://x; ...` through.
- Tests: tests/core (11 checks: SysV IPC incl. a 4-process x 3-thread stress test, ARMv8.0-only), tests/rootfs/run-tools.sh (14:
  bridge protocol against a stand-in, pkg mirror with local mirrors, pkg proxy), tests/app/run-jvm.sh (18: keys, links, find),
  tests/app/run-bidi.sh (64 JUnit tests of the RTL renderer), and bridge checks in tests/android11/run.sh (emulator, phone).

## 0.1.2-cli-a31 — 2026-12-29 (prerelease)

Three debugging passes over the whole project, each with other tools.

### Pass 1: static analysis of the C code (clang static analyzer, cppcheck)
- loader.c: the ELF program headers were used without checking that pread got them all; a short read now ends with "bad ELF program headers".
- trap.c `do_exec`: the result of fstat was overwritten unread; a failed fstat now fails the exec instead of judging a garbage mode.
- unpack.c: fstat of the archive and of a hard link's source unchecked (garbage size and mode on failure); checked now.
- sysv.c: shm ids came from an unchecked getrandom (garbage on failure); there is a fallback now.
- loader.c, unpack.c: messages read a byte past their limit before checking it (`b[i] && i < n`, now `i < n && b[i]`).
- Most other reports were false positives: the analyzers do not know that the inline `svc` system calls fill their buffers.

### Pass 2: scripts (shellcheck, pyflakes)
- **rootfs sysusers: command injection.** Each sysusers.d line went through `eval`, so `$(...)` or backticks in a line ran as a
  command, at every start, also from files in ~/.local/pkg. Lines are split with xargs now, which keeps quotes and runs nothing.
- tests/swap.sh: `rm -rf "$o/home"` guarded against empty variables (`${o:?}`).
- Python tests: no findings. Remaining shellcheck notes are style (word splitting of file lists without spaces).

### Pass 3: running it (fuzzing, valgrind, strace)
- **pty relay never ended for a stopped job.** After ^Z the app closing the session sent only SIGHUP, which a stopped process does
  not get until it runs again: the relay waited forever (found by fuzzing the relay with random input and size frames, confirmed with
  strace). It now sends SIGCONT after SIGHUP, and 3 s later goes on to SIGKILL when the program still runs.
- unpack: 1,700 mutated archives (bytes changed, cut, inserted; ustar, GNU and pax), no crash and no hang. valgrind (memcheck) on
  unpack, the pty relay and the loader: no errors.

### Tests
- tests/core/run-core.sh: 9 checks, new ones for the stopped job and for sysusers.

## 0.1.1-cli-a31 — 2026-12-29 (prerelease)

### Fixed
- **The app closed at once on every phone.** `Main` set the terminal's typeface before its text size; the renderer is made by
  `setTextSize`, so `setTypeface` dereferenced a null renderer (NullPointerException in `onCreate`). The size is set first now, and
  `TerminalView.setTypeface` does nothing while there is no renderer yet.
- **pty relay could hang for good** (core/pty.c): the terminal's master is non-blocking and input was written with a loop that retried
  EAGAIN without reading the program's output. A program that writes much before it reads its input (a paste into a busy shell) filled
  both queues and the relay spun at 100% CPU forever. While the input queue is full the relay now waits with ppoll and passes the
  program's output on; it stops waiting when the program has ended.
- **exec of a script with a long `#!` argument** (core/trap.c): the rest of the line (up to 250 bytes) was copied into a 128-byte
  stack buffer, overwriting the interpreter's name (exec failed with ENOENT, or worse). The buffer is as large as the line now.
- **unpack, GNU long names and links** (core/unpack.c): up to 64 KB were copied into the 8 KB name/link buffers. Too long now ends
  with "name too long".
- **unpack, pax records**: a record length larger than the header made the parser write past its end. Records are checked against the
  header now ("bad pax header").
- **unpack, root + name**: the joined path could run past the 8 KB path buffers (for files and hard links). Checked now ("path too long").
- **SysV shm attachment table full** (core/sysv.c): the 513th `shmat` mapped the segment but did not record it, so `shmdt` could never
  unmap it. It is refused with EMFILE now and nothing stays mapped; `shmat` of a segment that cannot be read is refused too.

### Tests and CI
- New `tests/core/run-core.sh`, run in the `native` job: one test per fix above (before the fixes: pty hang, shebang ENOENT,
  pax header accepted, shm mapping left behind; the unpack name and path tests check the archive is refused before any copy).
- CI: the rootfs job's `tee` into the root-owned work/out now runs with sudo; `tests/api30-check.py` reads API levels such as "37.0".

## 0.1.0-cli-a31 — 2026-12-29 (prerelease)

### Removed (CLI only)
Each part was checked for users in the runtime path before it was removed (grep of the loader, system-call layer, app, init and
image scripts); none of the remaining code references it.

| Removed | What it was | Why it could go |
|---|---|---|
| `xdriver/` | Xorg video driver (nixbox_drv.c, proto.h) | X11 only |
| `gpu/` | virglrenderer server + Android EGL patch (libvirgl.so) | GPU only |
| `rootfs/mesa.patch`, `mesa.sh`, `turnip.profdata`, `builder.sh` | Mesa Turnip/zink build and its builder image | GPU only |
| `app/native/display.c`, `camera.c` (libnbdisplay.so) | ANativeWindow/AHardwareBuffer display bridge, camera frames; linked against libandroid/libnativewindow copied from a phone | desktop/camera only; with it went the need for phone libraries and the NDK-style JNI build |
| `app/src` Scene, Keys, Clip, Cameras, Phone, Native, Start, Settings | animated start page, X key codes, clipboard provider, camera streaming, GPU/battery probes, JNI bindings, desktop settings (scale, fps, GPU driver, edition) | desktop only |
| `core/camera.c`, `camera.h` | V4L2 emulation over Android cameras (open/ioctl/stat of /dev/video*) | camera only; the seccomp filter no longer traps 'V' ioctls |
| `core/cgroup.c` | fake cgroup v2 tree in memfds for systemd | only systemd used it; systemd is gone |
| GPU paths in `core/trap.c`, `hardware.c` | /dev/kgsl-3d0 and /dev/dma_heap pass-through, GPU busy file | no GPU access at all |
| `rootfs/files` X11, firefox, fontconfig, pulse, chromium flags, video4linux and PCI stand-ins, systemd units/drop-ins, desktop session | desktop configuration | desktop/systemd only |
| `rootfs/src/clipboard.c`, `manager.c` | X clipboard bridge, systemd LD_PRELOAD helper | desktop/systemd only |
| `rootfs/units.sh`, `sync.sh` | systemd unit masking, Docker sync | systemd/Docker only |
| Packages | xorg-*, mesa, vulkan-*, pulseaudio, alsa, v4l-utils, dbus session, fonts, icon themes, xterm, xdotool, Chromium/Firefox, Aurora | not in `rootfs/packages.txt` any more; the build fails if systemd, xorg-server, wayland, mesa, libx11 or fontconfig get pulled in |
| Tests | GPU, pointer, touch, rotate, CDP/Chromium game, image, delay, load, phone, start, put, ssh | graphics or replaced by the new suites |
| Permissions | RECORD_AUDIO, CAMERA, FOREGROUND_SERVICE_MICROPHONE/CAMERA, WAKE_LOCK | no sound, no camera |

### Native runtime (core/)
- **Kernel 4.14 (A31): `MAP_FIXED_NOREPLACE`.** Kernels before 4.17 ignore the flag and treat the address as a hint. `far_mmap`
  placed V8-style reservations with it and accepted whatever address came back. Now `at_exactly()` checks each result and unmaps a
  misplaced mapping (-EEXIST), so the search goes on correctly.
- **Real kernel version in `uname`.** Upstream reported 7.4.0 so that programs would expect a new kernel; on 4.14 that makes programs
  try features that are missing. Now the phone's release is reported; `/etc/nixbox/kernel-release` can override it. The host name
  comes from `/etc/hostname` (default `galaxy-a31`) instead of a fixed `nixbox`.
- **Android 11 seccomp audit** (bionic android11-release SYSCALLS/WHITELIST/BLACKLIST): 131 arm64 calls are blocked for apps. The
  SIGSYS handler itself only issues allowed calls (checked: none of `accept, chroot, clone3, close_range, epoll_pwait2, faccessat2,
  fchmodat2, fsopen, mount, openat2, set*id, setgroups, shm*, umount2` is made by the handler; each is emulated or answered), so a
  trapped call can never raise a second, fatal SIGSYS inside the handler.
- No cgroup emulation, no systemd preload, no camera or GPU code (see above). `init_pid()` (the init shown as pid 1) moved to hardware.c.
- **New `libnbpty.so`** (core/pty.c): a static pseudo-terminal relay. Opens /dev/ptmx, starts the shell as session leader with the
  pts as controlling terminal (IUTF8 set), relays to the app through pipes; window size travels in-band as `0xff R1 R0 C1 C0` (UTF-8
  never contains 0xff); exit code of the shell, or 128+signal. The app needs no JNI library.
- **Build** (core/build.sh): any clang ≥ 15 (`CC=`), fetches AOSP bionic's UAPI headers and zstd when missing; `-march=armv8-a
  -mtune=cortex-a55` — tuned for the Helio P65 (2× A75 + 6× A55) but ARMv8.0 code. `-mcpu=cortex-a55` was tried first: it put 41
  LSE atomic instructions into libnixbox.so, which crashed with "Illegal instruction" on an ARMv8.0 CPU (qemu Cortex-A57); the A31
  itself has LSE, but the APK must not crash on Cortex-A53 phones.

### Service manager instead of systemd
- systemd needs kernel ≥ 5.4 features (pidfd, cgroup2) plus mounts and namespaces that apps never get, so it cannot run on the A31.
- `/usr/lib/nixbox/init` (bash): cleans /run, writes /proc stand-ins (kernel release, host name), makes users from sysusers.d,
  creates pacman's keyring on the first start (a unique local key per install, not one shared in the image), starts services marked
  enabled, then waits; on TERM it stops the services. The app restarts it when it dies (up to 3 quick failures).
- `nbsv`: runit-style supervisor. `/etc/nixbox/sv/NAME/run` (+ `enabled`, `respawn`, `description`); `nbsv list|status|start|stop|
  restart|enable|disable|log`; `nbsv run NAME -- CMD` supervises an ad-hoc background program without root. Each service runs in its
  own session, so stop reaches all its processes; output in /var/log/nixbox/sv/NAME.log.
- `systemctl` stand-in: start/stop/restart/status/enable/disable/is-active/is-enabled map to nbsv; daemon-reload etc. succeed quietly.
- `nixbox-cli-base`: an empty pacman package that provides `systemd=999` and `dbus-units`, so pacman 7 (which depends on systemd)
  and `pkg` never pull systemd (≈50 MiB) in. systemd-libs and dbus libraries stay as real packages.
- `/usr/lib/nixbox/sysusers`: stand-in for systemd-sysusers (u, u!, g, m lines) — creates alpm, dbus, git, uuidd, nobody, wheel...
  Runs in finish.sh, at every start and after `pkg i`.
- sshd is an optional service (`nbsv start sshd`), 127.0.0.1:8022, host key made on its first start.

### Root file system (rootfs/)
- `packages.txt`: filesystem glibc bash coreutils busybox util-linux procps-ng psmisc findutils grep sed gawk which file diffutils
  less tar gzip xz zstd bzip2 nano pacman archlinuxarm-keyring ca-certificates sudo shadow openssh git curl wget iproute2 iputils htop tzdata.
- BusyBox evaluated: kept as one 1 MB binary for applets no base package provides (`hostname`, `nslookup`, `vi`, `ifconfig`, `netstat`,
  `traceroute`, `nc`, `unzip`), not as a replacement for coreutils/util-linux (pacman, git and scripts expect GNU behaviour).
- Development tools are not in the base: `pkg i python gcc clang make cmake vim`. glibc's and the kernel's C headers, glibc's start
  files and libc_nonshared.a stay so that `pkg i gcc` can compile at once.
- Trimmed through pacman (database stays true, `pkg` restores on demand): binutils, perl (+ perl-error, perl-timedate, perl-mailtools,
  db5.3), pinentry, libsecret, glib2, libsysprof-capture.
- Locales: en_US.UTF-8 and fa_IR.UTF-8 compiled with localedef into locale-archive; messages kept only for en*/fa*; pacman.conf
  `NoExtract` keeps future installs equally small. No man/info/doc, no caches, no sync databases, no host keys in the image.
- pacman.conf: `DisableSandbox`, `DownloadUser` off (Landlock and dropping to `alpm` need kernel features/rights an app lacks), no `CheckSpace`.
- `build.sh`: plain chroot of the Arch Linux ARM tarball on an aarch64 host (no Docker); `finish.sh`: checks with the dynamic linker
  that every ELF file of the base finds its libraries.
- Host name `galaxy-a31`, prompt `nixbox@galaxy-a31:~$`, `/etc/os-release` link, motd.

### Android app (app/)
- **minSdk 30** (Android 11), targetSdk 34, compiled against API 35. Application id **org.nixbox.cli.a31** (installs beside
  `org.nixbox`), label "NixBox CLI", version 0.1.0-cli-a31 (code 1).
- **API changes for Android 11**, each found in upstream's code and replaced:
  - `POST_NOTIFICATIONS` (API 33): requested only when `SDK_INT >= 33`.
  - `getOnBackInvokedDispatcher` (33): replaced by `onBackPressed` (hides the keyboard, then moves the task back).
  - `startForeground(id, n, FOREGROUND_SERVICE_TYPE_SPECIAL_USE|MICROPHONE|CAMERA)`: special use only, typed call only on API ≥ 34,
    `startForeground(id, n)` on 30–33; manifest `foregroundServiceType="specialUse"` with its subtype property.
  - `InputStream.readAllBytes` (33, used in Box and Release): replaced by a loop (`Device.readAll`).
  - `Intent.getParcelableExtra(String, Class)` (33): the API 30 form.
  - `Build.SOC_MODEL` / `SOC_MANUFACTURER` (31): only on ≥ 31; on Android 11 the SoC comes from `getprop ro.soc.model` /
    `ro.board.platform` (mt6768 → "MediaTek Helio P65 (MT6768)") — no hidden API.
  - `appCategory` manifest attribute dropped; D8 `--min-api 30`; display cutout mode `shortEdges`.
  - Window insets: `setDecorFitsSystemWindows(false)` + `WindowInsets.Type.systemBars|displayCutout|ime` (all API 30).
- `tests/api30-check.py`: reads every framework/java.* reference in the compiled classes (javap) and checks it against
  `api-versions.xml`; fails on anything above API 30 that is not on its short, hand-checked list of version-guarded uses.
- **Terminal UI**: Termux's terminal emulator and view (Apache-2.0, v0.118.1) with a rewritten `TerminalSession` that runs
  `libnbpty.so` → `libnixbox.so ROOT 1000 /home/nixbox /bin/bash --login`; multiple sessions (tabs, `+`, long press to close);
  extra keys ESC TAB CTRL ALT - / | and arrows; pinch zoom; copy/paste; ⋮ menu.
- **Start flow**: the terminal opens at once and prints the banner with real values (Build.MODEL, SoC, cores and max clocks from
  cpufreq, os.arch, Android release/API, kernel, "GPU: Disabled"), "Initializing Linux..." (with download/unpack progress),
  "Starting shell...", then the login shell.
- **Runtime compatibility checks** before Linux starts (written to files/compat.txt, shown by ⋮ → Compatibility report): arm64 ABI,
  API ≥ 30, seccomp in /proc/self/status, kernel version (NOTE below 4.17), native runtime executable, /dev/ptmx, free storage.
  Any FAIL stops the start with the reason.
- **Release source**: `Release.REPO = Ahuracode/NixBox-CLI-A31`; the newest release *including prereleases* is found through the
  GitHub API (GitHub's "latest" skips prereleases); `latest.json` → `apk` and `rootfs.cli`; SHA-256 checked; resumable download.
- **Init supervision** in the service: restarts the init when it is killed; `/run/nixbox/ready` gates the shells.
- **Storage report** (⋮ → Storage used): APK size, Linux total, `~/.local/pkg`, home, /tmp + /var/tmp, pacman cache, free space —
  measured on the phone when asked.
- Removed: Settings/edition/GPU/scale/fps, start page, camera/mic/speaker threads, clipboard provider, display surface.
- `app/build.sh`: no NDK, no phone libraries; aapt2 (`--debug-mode`, as upstream), javac, d8, zipalign, apksigner; ROOTFS=1 for an
  offline APK.

### Tests
New suites (all in `tests/`):
- `cli-suite.sh` — in-Linux checks (also installed in the image at /usr/lib/nixbox/tests/): arm64 exec, identity, host name, real
  kernel, shell init and prompt, pipes/text tools, busybox applets, base tools, no systemd/X11/Mesa, files, 64 MB I/O, directory
  permissions, links, 200 processes, parallel processes, ps, background jobs, nbsv supervision, sudo, signals (USR1 trap, TERM,
  timeout INT, kill -9 of a process group), locales, Persian text/file names/collation, persistence marker, DNS (getent, nslookup),
  HTTPS (curl, wget), git clone, `pkg i/rm`; with FULL=1 python and a C compile with gcc.
- `host/run-host.sh` — unpack with libunpack.so, init, pty relay (commands, prompt, size, controlling tty, exit code, resize frame),
  the suite, sshd + ssh login, restart persistence, kill -9 recovery. `WRAP=a11filter` runs all of it under Android 11's filter.
- `android11-seccomp/` — `gen.py` derives Android 11's arm64 app seccomp allowlist from bionic android11-release; `a11filter.c`
  installs it (SECCOMP_RET_TRAP, as zygote does) and runs a program under it.
- `kernel414/run-vm.sh` — Ubuntu 18.04's arm64 kernel **4.15** in qemu (TCG, ARMv8.0 Cortex-A57 CPU) running `vm-test.sh`.
- `api30-check.py` — see above.
- `android11/run.sh` — the adb suite for a phone or emulator (install, minSdk, native libs, side-by-side, rootfs push/download, first
  start, compat checks, the in-Linux suite through run-as, typing into the terminal, app restart persistence, init kill -9 recovery,
  app process kill recovery, shut down, logcat crash check).
- `swap.sh` (upstream) kept.

Results recorded on 2026-12-29 (local runs; CI repeats them on every push):

| Where | Result |
|---|---|
| host: ARM64 Linux 6.12 (Hark sandbox, Debian 13), NET=1 FULL=1 | 56/56 PASS (incl. python, gcc compile, sshd+ssh, restart, kill -9 recovery) |
| host + Android 11 app seccomp filter (a11filter), NET=1 FULL=1 | 56/56 PASS |
| Linux 4.15 VM (qemu TCG, Cortex-A57/ARMv8.0) | engine, pty, suite offline parts, sshd, restart, recovery PASS; see the CI log for the network part |
| API 30 static check | PASS: 1066 framework references, 3 guarded newer ones |
| Android 11 emulator (x86_64 + ARM translation) | CI job `emulator`, informational |
| Galaxy A31 | **not run** — see TESTING-A31.md |

### Measured sizes (2026-12-29 local build; the release page lists the CI build's)
| | bytes |
|---|---|
| APK (3 static native libraries, no JNI) | 185,196 |
| rootfs-cli.tar.zst (zstd -19) | 67,791,239 |
| rootfs extracted (du -sb after libunpack.so, before first start) | 368,427,919 |
| `pkg i python` (~/.local/pkg, incl. 11.2 MB package databases) | 106,707,765 |
| `pkg i python gcc` | 351,605,277 |
| /tmp, /var/tmp, pacman cache after pkg i | 0 (pkg deletes downloaded packages) |
| memory (host, ARM64 Linux 6.12, not the phone): init RSS 3.6 MB, login bash 4.7 MB, pty relay 20 kB | |
Upstream for comparison (its README): 150 MB (lite) / 300 MB (full) compressed, 1.6 / 2.5 GB free space needed.
