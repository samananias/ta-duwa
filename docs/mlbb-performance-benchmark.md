# MLBB performance benchmark

**Goal:** Find out whether stutter comes from Boost, capture, or the game-audio recording path. Start with the phone where lag was reported. This is a baseline procedure, not an FPS guarantee.

## Set up

1. Connect one authorized physical phone and run `./scripts/device-test.ps1 -Action check` from the repository root in PowerShell. Use the current installed build for the first baseline; record its build identifier. Record the phone model, Android version, game version, Boost settings (including auto-restore), and whether the overlay is enabled.
2. Fix MLBB graphics and FPS cap, display refresh setting, brightness, power mode, charging state, network, and available storage conditions. Use the same practice map, hero, and repeated movement/combat sequence. Keep the overlay off for the first baseline, or use the same setting in every run and note any unavoidable differences. Don't interact with the overlay or run latency probes during the measured window.
3. Pick an FPS tool that measures **presented frames from the MLBB game surface**. Save the raw export and identify its layer and timestamp source. Verify the timestamps update during active gameplay and aren't from the display refresh, overlay, launcher, or capture surface. Perfetto's FrameTimeline docs note a SurfaceView limitation; if you cannot obtain valid game-surface timings, mark gameplay metrics **unmeasured**, not passed. Use the same instrument and settings in every run, and avoid pulling files or running extra diagnostics mid-window.

## Run the comparisons

| ID | Boost | Recording | Purpose |
| --- | --- | --- | --- |
| A | Off; confirm any previous session was restored | Off | Game baseline |
| B | On, using the affected player's preset | Off | Isolate the current boost preset versus A |
| C | Same as B | Balanced 30, muted | Estimate the muted recording path's overhead versus B |
| D | Same as B | Balanced 30, Game Audio | Measure the full screen + audio path versus B |

- Run three matched blocks of A–D. Rotate order (for example `A B C D`, `C D A B`, `B A D C`), and restore Boost after each boosted run. Bring the phone back to a comparable starting temperature before every run. If restoration is pending, resolve it before another run.
- Allow the same warm-up period before each run. Measure three minutes of the same active sequence after launch and any recording consent prompts. Note startup hitches separately. Capture before/after thermal status; note visible hitches and their approximate timestamps, network spikes, and any requested-versus-actual recording differences.
- Run a separate matched **15-minute B/D pair** to catch heat-related slowdown. Log the full run and compare the final five minutes separately. If D fails, repeat the matched B/D comparisons using the existing Lightweight mode for D. If Boost itself regresses against A, run a separate one-setting-at-a-time comparison before changing the default preset.
- **D versus C is not an AAC-only comparison:** muted and game-audio recording use different pipelines. If hitches repeat near the auto-restore cadence, reproduce with one paired Boost-only run with auto-restore on and one with it off. Restore manually after the off run; cadence alone is not proof of causation.

## Check playback and score the results

Copy [the results CSV](mlbb-performance-results-template.csv) to a local working file and add a row for each measured window. For game metrics, use median FPS across complete one-second windows and p95 of consecutive presentation-time gaps from the verified game surface. Keep those definitions unchanged between runs. Summarize each condition by the median of its per-run metrics; keep the individual rows so noisy runs are visible. Compare sustained-test windows separately from short runs.

After stopping the run, pull the clips with `./scripts/device-test.ps1 -Action pull` (this copies all TaDuwa MP4s to `device-recordings`). Match each local clip to its run ID. If `ffprobe` is installed, use it on the host:

```powershell
$clip = Read-Host 'Path to the pulled MP4 for this run'
ffprobe -v error -show_entries 'stream=codec_type,codec_name,width,height,avg_frame_rate,start_time,duration' -of json "$clip"
ffprobe -v error -select_streams v:0 -show_entries 'packet=pts_time' -of csv=p=0 "$clip" > video-pts.csv
```

- The first command checks stream presence and output profile, not the exact encoder implementation; log the on-device encoder name only if observed. Look for large consecutive gaps in sorted video presentation timestamps while the game is visibly moving. The MP4 describes **capture**, not game FPS.
- Play the D clip. Check for audible game audio, gaps, and sync against repeatable visible actions with sound near the start and end. An audio track can be present but silent; stream durations alone don't establish sync. A mute fallback is not a valid Game Audio pass.
- Outside the timed benchmark, smoke-test a short Game Audio clip, pause/resume, and stopping while paused. Check that each saved clip opens, that paused content is absent, and that the last active section retains audio. If needed, inspect `adb logcat -d -s TaDuwaRecorder` after the run for the actual video encoder, audio capture failure, or an AAC shutdown timeout.
- **Proposed recording gate, D versus B:** median game FPS loss `100 × (B − D) / B` ≤ **3%** and p95 frame-gap increase `100 × (D − B) / B` ≤ **5%**. Require no recurring new hitches, audible game audio with no progressive drift, and a playable MP4. Apply the same gate to the final five minutes of the sustained pair. Repeat borderline runs if ordinary run-to-run variation can explain the difference. A pass applies only to the device, build, preset and profile tested.
- Report B versus A independently; record network timing separately from rendering. Missing game metrics, invalid runs, or unstable baselines mean **inconclusive**. If both recording profiles fail, preserve the traces and clips and use the first reproducible failure to choose the implementation work.

Tool references: [Perfetto FrameTimeline](https://perfetto.dev/docs/data-sources/frametimeline) and [ffprobe](https://ffmpeg.org/ffprobe.html).