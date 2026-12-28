# NixBox

Arch Linux ARM64 with an X11 desktop as an ordinary Android app. No root, no virtual machine: like PocketNT does for Windows, programs run
natively as Android processes, and the few system calls Android forbids are caught (seccomp) and answered inside the process.

- Desktop: aurora-wm at the phone's real resolution, one X pixel to one pixel of the phone; it turns with the phone
- systemd as the real service manager: `systemctl`, `systemctl --user`, `journalctl`, units that start by themselves
- One clipboard for Android and Linux, text and pictures
- GPU: Vulkan through Mesa Turnip on the phone's own driver, OpenGL through zink; WebGL and WebGPU in Chromium
- Sound, microphone, both cameras (`/dev/video0` front, `/dev/video1` back), touch, keyboard, mouse
- User `nixbox`, password `nixbox`, `sudo` without password, SSH server on
- The phone's storage at `/android/storage`, also `~/storage`

**Change the password (`passwd`) if others share your network: SSH accepts the default one.**

## Programs

    pkg i firefox      install (also: pkg a)
    pkg f editor       find
    pkg rm firefox     remove

They are Arch's own packages, put into `~/.local/pkg`.

## Build

    ./core/build.sh                 the loader and system call layer
    ./rootfs/mesa.sh                Mesa with our patch
    ./xdriver/build.sh              the X driver
    ./rootfs/build.sh               packages (rootfs/packages.txt)
    ./rootfs/finish.sh              the image, zstd -22, with the latest release of Aurora (AURORA=v0.6.7 takes that one)
    ROOTFS=1 ./app/build.sh         ~/nixbox-work/out/NixBox.apk

Needs docker with ARM64 emulation and clang 15. `core/` catches system calls, `xdriver/` is the X driver, `app/` the Android side.

## Test, on a phone

    export ADB="adb -s SERIAL"
    ./tests/start.sh /tmp; ./tests/phone.sh; ./tests/ssh.sh 'bash -l' < tests/gpu.sh; ./tests/rotate.sh
    python3 tests/game.py URL-PART 6        a game in Chromium, player moving (Chromium with --remote-debugging-port=9333)

## Limits

- systemd's cgroups are kept by `core/cgroup.c`: services are tracked and stopped as groups, but limits (MemoryMax, CPUQuota) and unit sandboxing do nothing. logind, udev, homed and polkit do not run.
- Android shows its clipboard only to the app in front: what is copied elsewhere arrives in Linux when you come back to NixBox.
- It runs on the phone's kernel; `uname` says 7.4.0 so that programs expect a new one.
- Android allows no sandbox inside an app: Chromium and Firefox run without theirs.
- A new version of the app does not replace an installed Linux; only a fresh install unpacks the image.
- Android's display setting limits what is shown: at "60 Hz" a game may draw 90 frames, but 60 are seen.
