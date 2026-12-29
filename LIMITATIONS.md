# Limitations of NixBox CLI on stock Android 11 (no root)

Written for the Samsung Galaxy A31 (SM-A315F, MT6768, Linux 4.14.186, Android 11). "Untested" means exactly that.

## What has not been tested

- **No physical Galaxy A31 (or any real Android 11 phone) was available.** Nothing here has run on the phone yet. Samsung's kernel
  additions (Knox/RKP, DEFEX, its SELinux policy), MediaTek's kernel and Samsung's background-process management are unknown factors.
  The checklist to close this gap is [TESTING-A31.md](TESTING-A31.md).
- What *was* tested (see [CHANGELOG.md](CHANGELOG.md#tests)): the native runtime on ARM64 Linux 6.12 (host), the same under a
  reconstruction of Android 11's app seccomp filter (host), on Linux **4.15** in qemu with an ARMv8.0 CPU (the nearest packaged kernel
  to 4.14), the APK's framework calls against API 30 (static check), and the app on an Android 11 x86_64 emulator where available
  (there the ARM64 runtime runs under Google's binary translator and its results do not represent a real ARM64 phone).

## Exact technical limits

### Kernel 4.14 (Galaxy A31)

| Feature | Since | In NixBox CLI on 4.14 |
|---|---|---|
| `MAP_FIXED_NOREPLACE` | 4.17 | silently ignored by 4.14 (treated as a hint). The system-call layer checks every placement and undoes misplaced ones (core/trap.c `at_exactly`). Programs that use the flag themselves outside the trapped >512 GB range (rare) get a hint-placed mapping, as on any 4.14 system. |
| `rseq` | 4.18 | ENOSYS (also blocked by Android 11's filter); glibc continues without it. |
| `clone3` | 5.3 | trapped, ENOSYS; glibc falls back to `clone`. |
| `pidfd_open`, `pidfd_send_signal`, `pidfd_getfd` | 5.3–5.6 | ENOSYS (pidfd_send_signal/getfd also blocked by Android 11). Programs that require pidfds fail; none in the base needs them. |
| `openat2` | 5.6 | emulated with `openat` (RESOLVE_* flags are ignored). |
| `faccessat2` | 5.8 | emulated with `faccessat`/`newfstatat`. |
| `close_range` | 5.9 | emulated (walks /proc/self/fd). |
| `epoll_pwait2`, `fchmodat2` | 5.11, 6.6 | emulated. |
| `io_uring_*`, `landlock_*`, `futex_waitv`, `memfd_secret` | 5.1–5.16 | ENOSYS; programs fall back or fail. pacman's Landlock sandbox is off (`DisableSandbox`). |
| cgroup v2, namespaces, `mount`, `pivot_root`, `chroot` | — | not available to apps. `mount`/`unshare`/`setns` answer EPERM, `chroot` is accepted and does nothing (sshd privilege separation). |
| `uname` | — | reports the phone's real kernel (4.14.x), not upstream's fake 7.4.0, so that programs do not assume newer features. Override: `/etc/nixbox/kernel-release`. |
| Virtual address space | — | Android arm64 kernels of this generation usually use 39-bit addresses (512 GB). Programs that reserve very large ranges (V8 with sandbox) may get less. Untested on the phone. |

### Android 11 app sandbox

- **Android 11's app seccomp filter** (zygote, from bionic android11-release) blocks 131 arm64 system calls. Those that programs use
  are answered in the process by NixBox's SIGSYS handler: the set*id family, setgroups, setfsuid/gid (emulated identities), accept
  (→ accept4), chroot, mount family (EPERM), SysV shared memory, semaphores and message queues (emulated with files in /dev/shm; semaphores ignore SEM_UNDO, GETNCNT and
  GETZCNT answer 0, msgrcv's MSG_COPY is ENOSYS). **POSIX message queues (`mq_*`) are blocked and not emulated: they answer ENOSYS.**
  `set_robust_list`, `rseq`, `pkey_*`, `io_uring`, `keyctl`, `bpf`, `kexec`, `swapon`, `reboot` etc. answer ENOSYS.
- **No real root, no real users.** Every Linux process is a process of the app's single Android user (uid 10xxx). `root`, `nixbox`
  and `sudo` are identities NixBox reports to programs; files are owned by the app on the disk and shown with a fitting owner.
  `chown` is accepted and does nothing; permissions between "users" inside Linux are not enforced against each other. Do not rely on
  user separation inside NixBox for security.
- **No execve of files in app storage** (Android 10+ W^X rule). NixBox never execs them: its loader maps programs with `mmap` (still
  allowed for app data on Android 11) and execs only `libnixbox.so` from the APK's native library folder.
- **Ports below 1024** cannot be bound by apps; NixBox moves them up by 8000 (22 → 8022).
- **ptrace** is allowed for apps, but gdb/strace see NixBox's SIGSYS traps; debugging works only partially.
- **SELinux** stays enforcing; nothing is bypassed. Device nodes beyond null/zero/random/tty/ptmx/pts are not available.
- **Background:** Android 11 has no "phantom process killer" (that is Android 12+), but Samsung's battery optimisation and the
  low-memory killer can end the app. Set the app's battery use to *Unrestricted*. When the app process is killed, Linux processes are
  killed with it; the home folder stays. When only the init dies, the app's service starts it again.
- **Storage:** `~/Android` needs "All files access" (⋮ → Allow phone storage, `MANAGE_EXTERNAL_STORAGE`). Android 11 allows it for
  sideloaded apps; Google Play would not.

### This edition by design

- **No GPU, no graphics, no desktop, no sound, no camera.** The clipboard, links, files, notifications and the battery are reached through the bridge commands (clip-copy, clip-paste, open, share, notify, battery). GPU devices are not opened or passed through.
  Programs that need X11/Wayland/OpenGL/Vulkan will not run.
- **No systemd.** Services run under `nbsv` (start/stop/status/enable, supervised background programs, logs). Unit files, socket
  activation, timers, `journalctl`, `loginctl`, user services, resource limits and sandboxing of systemd do not exist. A `systemctl`
  stand-in maps start/stop/restart/status/enable/disable/is-active to nbsv. Package scriptlets that call `systemd-sysusers`/`systemd-tmpfiles`
  are not run; users and groups from `sysusers.d` are made by `/usr/lib/nixbox/sysusers` (at start and after `pkg i`), tmpfiles are not.
- **Trimmed packages** (removed through pacman, so `pkg i` brings them back when something needs them): binutils, perl (git's
  send-email/svn/instaweb need it), pinentry, libsecret, glib2. C headers other than glibc's and the kernel's are removed:
  building against a library of the base (e.g. zlib, openssl) needs its headers: `sudo pacman -S --overwrite '*' zlib`.
- **Locales:** only en_US.UTF-8 and fa_IR.UTF-8 (plus C/POSIX). Others: edit /etc/locale.gen and run `sudo locale-gen` after
  `sudo pacman -S glibc` brings the locale sources back.
- **Persian in the terminal:** UTF-8 input and output, Persian file names, collation and locale work (tested on the host). The terminal
  (Termux's emulator) does not shape Arabic-script letters or reorder right-to-left text: Persian appears as isolated letters, left to
  right. Untested on the phone with Samsung's keyboard.
- **The APK is debuggable** (as upstream NixBox's), so `adb run-as org.nixbox.cli.a31` can read the app's data. This is what the adb
  test suite uses. Anyone with USB debugging access to an unlocked phone can therefore read the Linux files.
- **Updates** come from this repository's GitHub releases (API, 60 unauthenticated requests per hour). An update of Linux keeps the
  home folder, passwords, SSH host keys and enabled services; other system changes are replaced.
- **Docker, kernel modules, FUSE, swap, real `ping` raw sockets, `iptables`** do not work (they need privileges or kernel access).
  `ping` works only if the phone allows ICMP datagram sockets for apps (untested on the A31).

## Unresolved hardware questions (Galaxy A31)

1. Does Samsung's 4.14 kernel accept a seccomp filter from an app process that already has Android's filter, and deliver SIGSYS with
   `si_code == SYS_SECCOMP` for both? (Works on stock Linux 4.15 and 6.12 with Android 11's filter reconstructed; not seen on Samsung.)
2. Does Samsung's SELinux policy allow `mmap(PROT_EXEC)` of files in the app's data folder for an app targeting API 34? (AOSP Android 11
   does; Samsung may differ.)
3. Does DEFEX/Knox react to processes that believe they changed their uid? (No real uid change happens.)
4. Is the kernel's user address space 39-bit, and does the loader's fixed address 0x3000000000 (192 GB) fit? (It fits 39 bits.)
5. Real speeds on the Helio P65 (unpack time, `pkg i` time, compile time), memory use and battery drain: not measured.

## Bridge, settings and display (0.2.0)

- **clip-paste** works only while NixBox is on screen: Android 10 and later give the clipboard only to the app in front. **open** and
  **share** start another app only then too; otherwise they post a notification to tap.
- **Persian and Arabic text** is laid out by Android (right to left, joined letters) span by span and fitted to the cells it takes in
  the terminal. The cursor still moves through the text in the order it was written (logical order), as in other terminals; a span
  with very wide or narrow letters is squeezed or centred. Not yet checked on the Galaxy A31 screen.
- **tmux sessions** live as long as the app's process: when Android ends NixBox (or Shut down), they end with it. After a restart the
  app opens as many tabs as before, with new shells.
- **Keep running** holds a partial wake lock and a Wi-Fi lock; on Samsung, also take NixBox out of "Sleeping apps" (the menu shows how).
- **Backup** is tar + zstd of /home/nixbox (with what pkg installed); **Restore** takes only the nixbox/ folder out of a backup. Before
  Linux is replaced by an update, a backup goes to the app's own storage (Android/data/org.nixbox.cli.a31/files/backups, the last two).

## Boot, widget, floating terminal, Tasker, Android API (0.3.0)

- All are inside the one app (Termux needs five extra apps). Not yet checked on the Galaxy A31; tested on the JVM and with a stand-in
  of the app's bridge only.
- **Boot**: Android sends "booted" only after the first unlock (the app's files are encrypted until then). Samsung holds it back for
  apps in "Deep sleeping apps".
- **Tasker**: any app that speaks Tasker's plugin protocol can start the scripts of ~/.config/nixbox/tasker with arguments it chooses
  (as with Termux:Tasker): keep only scripts there that are safe to run that way. "Wait for the result" waits 9 s at most.
- **Widget and shortcuts** carry a secret of the app; reinstalling the app (not updating it) makes old shortcuts stop working.
- **termux-dialog, termux-fingerprint, termux-wifi-enable** need NixBox on screen (Android 10+ rules); the first termux-location asks
  for the permission there too. Not there: SMS, calls, contacts, camera photos, microphone, NFC, infrared, USB, the keystore.
- **zsh** is the login shell from 0.3.0, also after an update (once; `chsh -s /bin/bash` goes back and stays). Scripts still use bash.
- The normal APK is no longer debuggable (a debuggable app retries a debugger every 2 s). For adb run-as and tests/android11/run.sh
  use NixBox-CLI-A31-debug.apk.
