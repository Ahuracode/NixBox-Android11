> Upstream NixBox development record (desktop/GPU era), kept for history. NixBox CLI results are in CHANGELOG.md and the CI logs.

# Test record, 2026-12-27, phone with Adreno 710, Android display setting at 60 Hz

| Check | Result |
|---|---|
| tests/phone.sh | 18 of 18 |
| tests/gpu.sh | all pass, glxgears 119.7 fps at 49% of one CPU |
| Chromium: WebGL, WebGPU | ANGLE Vulkan on Turnip 118-120 fps; adapter qualcomm adreno-7xx |
| Chromium: camera, mic, sound, touch | pass; both cameras 1280x720 at about 15 fps (indoors, evening) |
| Flicker in Comet Night 7 | before: 45 of 176 recorded frames were old ones; after: 0 of 171 (standing and walking) and 0 of 245 (all scenes, fresh install). A camera swing by tests/game.py can count as a false hit |
| Fresh install of the release APK | unpacks in about 30 s, phone.sh 18 of 18, `pkg i chromium`, the game starts with the shipped flags |

Comet Night 7, window 920x699, the game's own counter: usually 75-95 fps. Lowest scene averages seen: 52 and 60, on different scenes in
different runs, single readings down to 41. So 60 is not held at every moment.

What did not help or was not the cause: TU_DEBUG=sysmem (91 against 93 fps); the panel rate (game at 90 with the panel at 60); minimum CPU
clock with uclamp (Android refuses it). The dips are probably the CPU governor: cores go down to 691 MHz during play. Not proven.

Load in the game: Chromium about 2 cores in all (105+65+33+10%), Xorg 19%, app 11%, pulseaudio 11%; 5.4 of 11.4 GB used on the whole phone.

# 2026-12-28: systemd, Aurora 0.6.7, clipboard, rotation (same phone, files put into the installed root; no fresh image built)

| Check | Result |
|---|---|
| tests/phone.sh | 24 of 24, with the new systemd, journal, sudo and clipboard checks |
| tests/gpu.sh | all pass, glxgears 120.3 fps at 42% of one CPU |
| tests/rotate.sh | 3 of 3; before, X changed its mode but kept the root window at the old size |
| systemd | start, stop, restart after kill -9, systemd-run, user manager; system start 1.06 s |
| sudo | 14-25 s with dbus-broker (its activation asks polkit, which it would have to start itself), about 35 ms with dbus-daemon |
| Clipboard | text both ways, also copied with NixBox in the background; PNG of 3 MB from Linux byte for byte; a built-in Android picture to Linux. Not tried: a picture from another app, pasting a Linux picture into one |

# 2026-12-28, evening: release 0.2.0 (driver, flags and Aurora of the release put into the installed root)

| Check | Result |
|---|---|
| tests/image.sh | full (1.2 GB) and lite (625 MB) pass |
| tests/phone.sh, gpu.sh, rotate.sh | 24 of 24; all pass, glxgears 119 fps at 41% of one CPU; 3 of 3 |
| Not tested yet | the first start of the released app: download from GitHub, unpack, desktop |

WebGL Aquarium, canvas 1024x1024, frames a second over 4 s, Chromium on Linux and Chrome Dev on Android in turn, three rounds, **battery saver on**:

| Fish | Linux | Android |
|---|---|---|
| 10000 | 32, 31, 35 | 46, 45, 52; 55 with only this tab open |
| 30000 | 13.3, 13.4, 14.8 | 8.6, 8.5, 8.7; 9.0 with only this tab open |

Final comparison, the same but charging and **battery saver off**, three rounds in turn:

| Fish | Linux | Android |
|---|---|---|
| 10000 | 35.1, 34.3, 34.2 | 60.2, 60.1, 60.0 (its limit) |
| 30000 | 14.9 to 15.0 | 11.8 to 12.1 |

Comet Night 7, page 1000x420 at 2, target 60, at most 120, one run each. **The game's own counter misleads on Linux**: it said 58 to 87, the display got 37.
Counted with `dumpsys SurfaceFlinger --timestats` over 12 s of play: Linux 443 pictures (37 fps), Android 475 (40 fps). The aquarium's counter is right: 158 pictures in 12 s, 13.2 fps, page 13.4.
Why pictures get lost between Chromium and the display in the game is not known yet.

Android's screenrecord drops pictures when Linux keeps the GPU full (51 in 16 s where the display got 13 a second); recording inside Linux with ffmpeg x11grab at 30 fps shows them.


## 2026-12-29: NixBox Beta 0.2.1 and 0.2.2

| Check | Result |
|---|---|
| "Could not start: 18446744073709551615" | reproduced: 0.2.0's libunpack.so on an emulated ARM64 6.12.122 kernel crashes with exactly this output; the new one unpacks, file identical. The test phone (kernel 6.6) does not show the fault |
| Chromium after the desktop, 0.2.1 on the phone | starts 5.1 s after Aurora, GDK_SCALE=2 as the desktop |
| Pointer, tests/pointer.sh, something drawing beneath it | old driver: 783 of 788 pictures without the pointer; new: 0 of 792. Control (drawing elsewhere): 0 for both |
| tests/image.sh | full and lite pass |
| Not tested yet | first start from the release nixbox-beta, and the new pointer, on the phone: it left the network |

The pointer was drawn into X's picture; X takes it out when something beneath changes and puts it back only before it sleeps, and the timer that shows the picture ran in between.

Beta 0.2.3: an update of Linux ended with "cannot move the home folder" on a user's phone. The app hid the reason, so **the cause is not known**. Now programs of Linux that survive are ended again before the move,
the move is tried three times, then the folder is copied, and the reason is shown and logged. tests/swap.sh: 7 of 7 (moved, refused and copied, folder made anew meanwhile, cut off in three places, no home folder). Not run on a phone yet.

Beta 0.2.4: **the cause is known.** systemd makes the root folder read-only (0555), so the app may take nothing out of it: neither move the home folder nor delete the old system. 0.2.3 copied the folder and then failed at "cannot delete".
The update code itself, run on the phone (f2fs, Android 16) as org.nixbox.dev on a small tree with these rights: the move of 0.2.2 is refused; 0.2.3 "cannot delete"; 0.2.4 passes, home kept, old system gone. tests/swap.sh now sets these rights: 7 of 7, and 0.2.3 fails it.
Not run: a whole update with the 324 MB download; the phone's link gave 23 KB/s.
