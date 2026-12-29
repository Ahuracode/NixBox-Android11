# Installing NixBox CLI (Galaxy A31 edition)

## What you need

- An ARM64 phone with **Android 11 (API 30) or later**. Made for the Samsung Galaxy A31 (SM-A315F); see [LIMITATIONS.md](LIMITATIONS.md)
  for what is and is not tested.
- About **600 MB free** for the first start: the download (about 68 MB) is unpacked to about 370 MB, then deleted. Optional packages
  need more (measured: python about 107 MB, python + gcc about 352 MB in `~/.local/pkg`).
- Internet for the first start (or the offline way below).

## Install

1. Download `NixBox-CLI-A31.apk` from the newest release: https://github.com/Ahuracode/NixBox-CLI-A31/releases
   (releases are marked *pre-release* until the app has been tested on a Galaxy A31).
2. Open it on the phone and allow the installation ("Install unknown apps" for your browser or file manager).
   The app id is `org.nixbox.cli.a31`; it installs beside upstream NixBox and has its own Linux and home folder.
3. Open **NixBox CLI**. The terminal opens at once and shows the phone's values, then
   - checks the phone (64-bit ARM, Android version, seccomp, kernel, pseudo terminals, free space),
   - downloads `rootfs-cli.tar.zst` from the newest release of **this** repository (never from upstream NixBox), checks its SHA-256,
   - unpacks it, starts the init and opens a shell: `nixbox@galaxy-a31:~$`.
4. Recommended on Samsung: Settings → Apps → NixBox CLI → Battery → **Unrestricted**, so that Android does not stop Linux in the background.

The notification "Linux is running" stays while Linux runs; its **Shut down** button (or ⋮ → Shut down Linux) ends every Linux process.

## Without internet (offline)

Put the root file system where the app looks for it before the first start:

    adb push rootfs-cli.tar.zst /sdcard/Android/data/org.nixbox.cli.a31/files/rootfs.tar.zst

(open the app once first so that the folder exists, then force-stop it). Or build an APK with the root file system inside:
`ROOTFS=1 ./app/build.sh` makes `NixBox-CLI-A31-offline.apk`.

## First steps

    passwd                         # change the password (nixbox)
    pkg i python                   # into ~/.local/pkg, without root
    pkg i gcc make cmake           # a C toolchain
    nbsv start sshd                # SSH on 127.0.0.1:8022; nbsv enable sshd: with every start
    ls ~/Android                   # the phone's storage, after ⋮ → Allow phone storage

From a computer: `adb forward tcp:8022 tcp:8022`, then `ssh -p 8022 nixbox@localhost`.

## Updates

⋮ → **Check for updates** asks GitHub for the newest release of this repository. A new Linux keeps your home folder (with everything
`pkg` installed), your password, SSH keys and enabled services; changes elsewhere (`sudo pacman`, `/etc`) are replaced.
App updates must be signed with the same key as the installed app.

## Uninstall

Uninstalling the app deletes its Linux and the home folder inside it. Copy what you want to keep to `~/Android` first.

## Build it yourself

Requirements: an aarch64 Linux host for the root file system (or GitHub Actions), clang >= 15 with lld, zstd, curl, the Android SDK
(a platform `android.jar` and build tools with aapt2, d8, zipalign, apksigner), JDK 17.

    ./core/build.sh                                  # work/out/libnixbox.so libunpack.so libnbpty.so
    sudo NIX_WORK=$PWD/work ./rootfs/build.sh        # packages (chroot of Arch Linux ARM)
    sudo NIX_WORK=$PWD/work ./rootfs/finish.sh       # work/out/rootfs-cli.tar.zst
    NIX_WORK=$PWD/work ./app/build.sh                # work/out/NixBox-CLI-A31.apk
    python3 tests/api30-check.py work/build/apk/classes $ANDROID_HOME/platforms/android-35/data/api-versions.xml
    tests/host/run-host.sh work/out                  # the runtime on this host (ARM64 Linux)

Signing: `KEYSTORE=... KS_PASS=... KS_ALIAS=... ./app/build.sh`; without them a debug key is made. The CI uses the repository secrets
`NB_KEYSTORE_B64`, `NB_KS_PASS`, `NB_KS_ALIAS`.
