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
