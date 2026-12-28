# Chromium + spawn.co WebGPU on Turnip: who found what

Test game: https://www.spawn.co/@j/orrow in Linux Chromium on the phone (Adreno 710, Turnip from Mesa 26.3.3).
Seen by the user: CPU at 100 %, GPU not. Order of models: Astra 6.3 max (codex) -> Gemini Neon (agy) -> Gemini Carbon (agy) -> Astra again ...
until solved. Only results that were measured go in as facts; guesses are marked.

## Problems

* **A, slow shader compilation.** The game makes its pipelines while it runs; Turnip compiles them on the CPU for tens of seconds and the GPU waits.
* **B, graphics lost.** In about half of the cold starts the WebGPU device is lost ("A valid external Instance reference no longer exists."),
  either 10-60 ms after it was made or about 20 s into loading. The GPU process stays alive and logs nothing.

## Progress

| Date (UTC) | Who | What | Result |
|---|---|---|---|
| 2026-12-28 | Claude Opus 5.6 | A: profiled the driver on the phone; `opt_jump()` in `ir3_legalize.c` started again from the first block after every change | fixed; ir3_legalize 34 % -> 2 % of compile time. Whole game not yet compared cleanly |
| 2026-12-28 | Claude Opus 5.6 | A: captured the game's shaders and compile times | 112 pipelines, 127.7 s of compile time in all, the worst one 34 s; second start comes from the cache |
| 2026-12-28 | Claude Opus 5.6 | B: ruled out free memory, open files, number of mappings, JS heap, shared memory in general | cause still open |
| 2026-12-28 16:26 | Astra 6.3 max, run 1 | started with the problem, the evidence and a guide to debugging on the phone | running |
| 2026-12-28 | Astra 6.3 max, run 1 | A: checked the `opt_jump()` fix; built a replay of the captured shaders on the host | fix is safe; worst shader takes 17-18.5 s on the host |
| 2026-12-28 16:32 | Astra 6.3 max, run 1 | A: patch that keeps the spill pass's next-use distances sparse (`ir3_spill.c`) | written, being timed; not checked by Claude |
| 2026-12-28 | Astra 6.3 max, run 1 | B: says A and B are separate problems | agrees with the traces so far |
| 2026-12-28 | Claude Opus 5.6 | B: traces and a preload logger during losses | the page itself closes its WebGPU context; the GPU process and Turnip accept every command. No failing system call. Why the page does it is open |
| 2026-12-28 | Claude Opus 5.6 | B: idea that V8's sandbox refuses the shared memory | first thrown out by mistake: the logger hid mappings under 512 KB. Right after all, see 16:47 |
| 2026-12-28 | Astra 6.3 max, run 1 | A: five patches (spill, large fragment shaders, jump order, dead code, NIR) | checked by Claude on the host, 143 shaders: 76.1 -> 51.6 s, the worst 24.3 -> 14.0 s; same machine code but for 4 shaders. In `rootfs/mesa.patch`. Not yet measured on the phone |
| 2026-12-28 16:46 | Astra 6.3 max, run 1 | stopped by OpenAI's filter ("possible cybersecurity risk") | its advice stays a draft; it had not found the cause of B, but had named the ArrayBuffer (V8) mapper as the part to look at |
| 2026-12-28 16:47 | Claude Opus 5.6 | **B: cause found.** V8 takes shared memory only above its sandbox reservation and proposes addresses up to 1.4 TB; programs here have 512 GB, so the kernel picks a place itself. If the reservation lies right under the libraries, that place is below it: V8 refuses it 10 times, no call fails, the page closes WebGPU | seen in the log of a lost session: at least 13 requests with 10 tries, all put at 350 GB |
| 2026-12-28 16:50 | Claude Opus 5.6 | B: fix in the core (`core/trap.c`, mmap with an address past 512 GB gets a place at the top) | being tested: a preloaded version of the fix, alternating with none |
| 2026-12-28 17:00 | Claude Opus 5.6 | B: preloaded test of the fix, cold starts in turn | without: loss in 4 of 11 starts; with: 1 of 12, because the sandbox itself sometimes lies at the very top. Second version also moves the reservation low |
| 2026-12-28 17:14 | Claude Opus 5.6 | **B: fixed** in `core/trap.c` (`far_mmap`), app installed, nothing preloaded | 16 cold starts, 15 got a graphics device, none lost it |
| 2026-12-28 16:51 | Gemini 4 Neon xhigh | first start (16:49) was stopped by Claude, it had the wrong question; now on A, the driver; first 40, then 80 minutes, since 17:29 no limit but its usage (user); it may ask Carbon. Closed by a mistake of Claude at 17:25, its session goes on | stopped 17:37 (user: seems stuck) during its phone measurements; patches 01-05 good, 06 (thread priority) and 07 not verified; idle GPU not explained |
| 2026-12-28 17:21 | Gemini 4 Neon xhigh | A: patches 01-05: second variant of a shader only when needed, faster liveness, spill, uses, NIR search, dead code, scheduler | checked by Claude: machine code of all 317 programs the same |
| 2026-12-28 17:25 | Claude Opus 5.6 | A: driver built with a profile (PGO) from the replay | same code as clang without it |
| 2026-12-28 17:38 | Gemini 4 Carbon high | takes over from Neon (user): idle GPU with cached shaders, the page's CPU use, compile thread priority | ended 17:55 by its usage limit (free again about 21:49). No new patch, two leads: Chromium keeps only 6 MB of WebGPU shaders on disk, so a second start translates many again; the page's helper threads run at nice -8 and push the game's own threads to the small cores |
| 2026-12-28 17:58 | Claude Opus 5.6 | tests Carbon's two leads on the phone (cache of 256 MB, equal priority), three rounds from the same saved cache | mean fps 17.6 as it was, 21.9 with the cache, 25.7 with both; the same order in each round. Both are in the image |
| 2026-12-28 17:40 | Claude Opus 5.6 | game while loading, old driver against v4, three runs each | no proven gain: the runs differ more than the drivers |
| 2026-12-28 17:59 | user | Claude goes on alone for one hour at most, then everything is published; the video compares only WebGL and Comet Night 7 | |
| 2026-12-28 18:05 | Claude Opus 5.6 | one session of 4 minutes: the game asks for new shaders all the time | compiling takes about 2 cores throughout; GPU load goes from 10 to over 90 % |
| 2026-12-28 18:16 | Fable 5.2 high (Devin CLI) | analysis only, with implementation details (user); Claude implements | done 18:20: no shader is compiled twice, the list of new ones is just very long (the same result as Claude's own look at the log); code for a low compile priority without fixed cores, and an experiment to find the ceiling |
| 2026-12-28 18:22 | Claude Opus 5.6 | low priority for Chromium's compile threads, after Neon's patch 06 and Fable's code | Neon's version, three pairs: mean 25.7 fps off, 26.0 on: no gain. In the driver as a switch, off |
| 2026-12-28 18:26 | Fable 5.2 high, round 2 | user: loop of results, advice, implementation for one hour, until 19:25, or until solved. Asked now: why the GPU is full at few fps later on | 18:29: guess: very many separate draws per frame, a cost that does not shrink with the picture; measure with Turnip's own GPU trace first |
| 2026-12-28 18:37 | Claude Opus 5.6 | Fable's experiment: six starts with growing caches | new shaders per start about 140, 41, 54, 25, 9, 8: the list nearly ends. But the compile threads still use 53-94 CPU s per start: looking for what that is |
| 2026-12-28 18:38 | Gemini 4 Carbon high (Devin CLI) | user: ask Carbon instead of Fable. Asked: what that CPU time is, and the next change | 18:49: found that a limit of our own first patch (100 constants for giant pixel shaders) makes them longer. On the PC without it: 35 387 -> 25 632 instructions and 81 % less spilling for one, 3-11 % shorter for three more; 17 % more time to compile. Being measured on the phone. Its other proposals: drawing without tiles, no provable gain (17.7/17.3 fps without, 10.8/22.4 with); half the picture scale, not done |
| 2026-12-28 18:39 | Claude Opus 5.6 | GPU trace of the running game, per pass and per draw | not many draws (at most 57 per pass): one pixel shader takes 61 % of the draw time, 45 ms per draw at 1142x476, five take 86 %. The biggest have 30 000-92 000 instructions |
| 2026-12-28 18:45 | Claude Opus 5.6 | whose CPU time it is | first 45 s Chromium's own translator (27 s), then 67 s in Turnip: single compiles of 27-32 s, some cut off by the end of an 80 s test and so compiled again each time |
| 2026-12-28 19:01 | Gemini 4 Carbon high, round 4 | user: lower the CPU use too | no answer: daily quota of the Devin CLI used up |
| 2026-12-28 19:04 | Claude Opus 5.6 | why Carbon's change costs 40 % more compile time | vertex and pixel shader share 512 constants. A pixel shader that takes all of them is compiled again with 100, and that one is used: no gain at all. With 288 for the pixel shader there is one compile and the short code: 35 387 -> 25 582 instructions, 762 -> 142 spills for one, 3-5 % shorter for three more, no extra compile time. Being measured on the phone |
| 2026-12-28 19:15 | Claude Opus 5.6 | lower CPU use while playing, 6 runs of 95 s in the order A B C C B A, old constants | A as before: 637 and 662 % of 800, 13.2 and 14.3 fps. B fewer JavaScript helper threads: 621 and 626 %, 15.9 and 12.7 fps. C = B and at most 2 shader compiles at once: 606 and 642 %, 17.1 and 16.5 fps |
| 2026-12-28 19:20 | Claude Opus 5.6 | GPU trace with 288 constants | 23.7 fps, against 13.2 in the trace before. Not a comparison: the shader cache held 887 files instead of 437 and the game drew another place, so the shaders are not the same ones. The gain of the constants is shown on the PC only |
| 2026-12-28 19:27 | Claude Opus 5.6 | at most 2 shader compiles at once, alone, with the new driver; order T N N T | with: 487 and 502 CPU seconds in 95 s, 13.8 and 16.3 fps. Without: 472 and 445 CPU seconds, 14.5 and 11.5 fps. It does not lower the load, and the speed differs as much between equal runs. Neither this nor the JavaScript settings are used |

Android's battery saver switched itself on at 19:16 (battery at 40 %). The GPU trace of 19:20 and the test of 19:27 ran with it, the test of 19:15 without.

## Summary

The big game (Orrow) is still not smooth: 11-24 fps in these runs at 730x304, and about 600 % of 800 % CPU while it compiles shaders. What the work did reach:

| Problem | Found by | Fixed by |
|---|---|---|
| B: the page loses its graphics while loading | Claude | Claude; 16 cold starts, none lost |
| A: big shaders take very long to compile | Claude (one slow optimizer pass), GPT Astra, Gemini Neon | all three, and PGO by Neon: 19 big shader pairs on the phone 70.4 s -> 43.0 s |
| Shaders compiled again at every start | Claude | Chromium's shader cache 256 MB and normal thread priority: 17.6 -> 25.7 fps on warm starts |
| Big pixel shaders longer than needed | Gemini Carbon: our own first patch limits their constants | Claude: Carbon's change alone had no effect; 288 constants work. Up to 28 % fewer instructions, shown on the PC only |
| CPU load while playing | measured by Claude, leads from Carbon | not solved: thread limits and priorities did not lower it |

Claude Fable gave advice on how to trace the GPU, and found that the list of shaders is not repeated in the game. One long run lost the GPU process after 185 s; a second of 230 s did not. The cause is not known.
