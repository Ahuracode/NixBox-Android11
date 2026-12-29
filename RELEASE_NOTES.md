**Prerelease. Not yet tested on a Samsung Galaxy A31 or any real Android 11 phone.** Please run [TESTING-A31.md](https://github.com/Ahuracode/NixBox-CLI-A31/blob/main/TESTING-A31.md) and report.

Based on NixBox by ecooxai — https://github.com/ecooxai/nixbox — forked with the author's permission, given by email 2026-12-29; original author retains rights to the original code.

NixBox CLI: Arch Linux ARM on Android 11+ as a text terminal. No root, no PRoot, no GPU, no desktop. The native engine of NixBox
(ELF loader + seccomp system-call layer) adapted to Linux 4.14 and Android 11; systemd replaced by the nbsv service manager.

0.3.3: Linux update needs about 580 MB free instead of 769 MB; a failed update starts the old Linux. 0.3.2: fixes zsh errors at every prompt (accept "Update Linux" after updating the app). 0.3.1: fixes the Linux update after 0.3.0 (same version as 0.2.0); after updating the app, accept "Update Linux". 0.3.0: boot scripts, home screen widget and shortcuts, floating terminal, Tasker plugin, 31 termux-* API commands, zsh as the login shell, fixes from a real A31 log; use NixBox-CLI-A31-debug.apk only for adb tests. 0.2.0: Android bridge (clipboard, open, share, notify, battery), Persian right-to-left text, keep running, logs, settings and themes, custom keys, find, backup and restore, SysV semaphores and message queues, pkg mirror and proxy; see CHANGELOG.md. 0.1.2: three debugging passes; fixes a command injection in sysusers and a hang of the terminal relay after ^Z, and adds checks found by static analysis. 0.1.1 fixed the crash at the first start (the app closed at once on every phone), a hang of the terminal relay and five memory bugs of the native core; see CHANGELOG.md.

Assets
- `NixBox-CLI-A31.apk` — the app (org.nixbox.cli.a31, minSdk 30), installs beside upstream NixBox
- `rootfs-cli.tar.zst` — the CLI root file system; the app downloads it by itself on the first start
- `latest.json` — versions, sizes and SHA-256 of both, read by the app

What was tested: the runtime on ARM64 Linux 6.x (also under Android 11's app seccomp filter) and on Linux 4.15 in qemu, the app's
API use against API 30; see CHANGELOG.md and LIMITATIONS.md for details and limits.
