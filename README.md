> **Based on NixBox by ecooxai — https://github.com/ecooxai/nixbox — forked with the author's permission, given by email 2026-12-29; original author retains rights to the original code.**
> Licensing of the original code follows that permission: upstream NixBox has no open-source license file, and this fork does not add one for upstream's code. See [NOTICE](NOTICE).

# NixBox CLI — Samsung Galaxy A31 Edition

**A command-line Arch Linux ARM on an Android 11 phone. No root, no virtual machine, no PRoot, no GPU, no desktop.**

This is a CLI-only edition of NixBox for the Samsung Galaxy A31 (SM-A315F, MediaTek Helio P65 / MT6768, Android 11, Linux 4.14).
It keeps NixBox's native engine: Linux programs run directly on the CPU as ordinary processes of the app, and the few system calls
Android forbids are caught with seccomp and answered inside the process. Everything graphical is gone: X11, Wayland, the X driver,
Aurora, browsers, Mesa, VirGL, Turnip, Zink, Vulkan, cameras, sound. The app is a text terminal; a small bridge reaches Android's clipboard, links, share sheet, notifications and battery.

```
NixBox CLI
==========
Device: SM-A315F (Samsung Galaxy A31)
CPU: MediaTek Helio P65 (MT6768), 8 cores: ...
Architecture: aarch64
Android: 11 (API 30)
Kernel: 4.14.186
GPU: Disabled
Initializing Linux...
Starting shell...

nixbox@galaxy-a31:~$
```
(Every value is read from the phone at run time; the lines above show what the Galaxy A31 is expected to report.)

## Status

**Prerelease, not yet tested on a Galaxy A31.** What was tested and where is in [CHANGELOG.md](CHANGELOG.md#tests) and
[LIMITATIONS.md](LIMITATIONS.md); the checklist for the phone is [TESTING-A31.md](TESTING-A31.md). Do not treat "Android 11 support"
as proven until that checklist has been run on the phone.

## Install

See [INSTALL.md](INSTALL.md). In short: install `NixBox-CLI-A31.apk` from the
[releases](https://github.com/Ahuracode/NixBox-CLI-A31/releases), open it; the first start downloads the CLI Linux
(`rootfs-cli.tar.zst`, about 68 MB) from this repository's releases, unpacks it (about 370 MB) and opens a shell.
The app id is `org.nixbox.cli.a31`, so it installs beside upstream NixBox.

## Using it

| | |
|---|---|
| `pkg i python gcc make cmake clang vim` | install Arch packages into your home folder, without root (`pkg f`, `pkg rm`, `pkg ls`, `pkg up`) |
| `sudo pacman ...` | change the system itself (emulated root; see LIMITATIONS) |
| `nbsv list`, `nbsv start sshd`, `nbsv enable sshd` | services (the service manager that replaces systemd) |
| `nbsv run NAME -- COMMAND` | a supervised background program; `nbsv log NAME`, `nbsv stop NAME` |
| `+` / long press on a tab | new terminal session / close it |
| `pkg mirror`, `pkg proxy socks5h://host:port` | the fastest Arch Linux ARM mirrors from here; a proxy for pkg, curl, wget and git |
| `echo hi \| clip-copy`, `clip-paste` | Android's clipboard (paste while NixBox is on screen) |
| `open URL\|FILE`, `share FILE`, `notify TITLE TEXT`, `battery` | the phone's browser or viewer, share sheet, a notification, the battery |
| `⋮` | paste, find in output, settings (colours, font, Persian text, tmux, extra keys), logs (view, share), keep running, battery exemption, back up / restore home, install Linux from a file, compatibility report, storage used, updates, shut down |
| tap a link; Ctrl+Shift+V/C/T/W/F, Ctrl+Tab | opens it; with a hardware keyboard: paste, copy, new tab, close tab, find, next tab |
| zsh | the login shell (0.3.0): completion, history search with ↑, suggestions, syntax colours; `chsh -s /bin/bash` for bash |
| `~/.shortcuts/NAME`, `~/.shortcuts/tasks/NAME` | scripts for the home screen: the NixBox widget, or ⋮ > Script shortcut (tasks run without a terminal) |
| `~/.config/nixbox/boot/NAME` (or `~/.termux/boot`) | run after the phone starts (Settings can also start Linux at boot) |
| `~/.config/nixbox/tasker/NAME` (or `~/.termux/tasker`) | Tasker: Action > Plugin > NixBox CLI, with arguments and %stdout/%stderr/%result |
| ⋮ > Floating terminal | a small terminal over other apps (needs "Appear on top") |
| `termux-location`, `termux-sensor`, `termux-tts-speak`, `termux-vibrate`, `termux-torch`, `termux-dialog`, `termux-fingerprint`, `termux-wifi-*`, `termux-volume`, ... | Termux:API's commands (31 of them, same options and JSON) |
| `~/.config/nixbox/keys` | the row of extra keys, one `LABEL SEQUENCE` a line (Settings > Edit the extra keys) |

The user is `nixbox`, password `nixbox`; `sudo` asks for none. sshd listens on 127.0.0.1:8022 only and is off until you start it.
**Change the password (`passwd`) before you open SSH to a network.**

## How it works

| Folder | |
|---|---|
| `core/` | `libnixbox.so`: ELF loader + seccomp system-call layer; `libunpack.so`: zstd/tar unpacker; `libnbpty.so`: pseudo-terminal relay. Static, no C library. |
| `app/` | the Android app (Java, no Gradle, no NDK): terminal (Termux's Apache-2.0 terminal emulator and view), service, download/update |
| `rootfs/` | the minimal Arch Linux ARM image: package list, build in a chroot, `nbsv`, init, `pkg`, `sysusers` |
| `tests/` | host, old-kernel (4.15 in qemu), Android 11 seccomp-filter, API 30 and adb (phone/emulator) tests |

## Build

    ./core/build.sh              native runtime (any clang >= 15 with lld; fetches AOSP bionic UAPI headers and zstd)
    sudo ./rootfs/build.sh       packages, in a chroot of Arch Linux ARM (aarch64 host, e.g. GitHub's ubuntu-24.04-arm)
    sudo ./rootfs/finish.sh      the image: rootfs-cli.tar.zst
    ./app/build.sh               NixBox-CLI-A31.apk (Android SDK build tools + platform; no Gradle, no NDK)

GitHub Actions ([.github/workflows/build.yml](.github/workflows/build.yml)) does all of it, runs the tests, and on a `v*` tag
publishes a prerelease with the APK, `rootfs-cli.tar.zst` and `latest.json`.

## Credits

NixBox CLI is upstream NixBox with most of it taken away and a little added. All credit for the engine goes to its author,
ecooxai. Upstream's own "Thanks to" list, Termux's terminal emulator and the other parts are credited in [NOTICE](NOTICE).
