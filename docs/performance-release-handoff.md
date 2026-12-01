# TaDuwa performance enhancement — release handoff

**Prepared December 1, 2026.** The recorder fix and network cleanup built successfully. Device acceptance is deferred until the affected phone is available. No release signing, installation, or publication was performed for this handoff.

## Pre-version-bump verification snapshot

This section records the earlier local `1.0.1` candidate for traceability. Its output paths may now contain newer artifacts; do not distribute the snapshot. For `v1.0.2` and subsequent stable releases, publish the versioned APK and an identical `TaDuwa.apk` asset so the portfolio's latest-release download link keeps working.

- App ID: `ph.taduwa.app`; configured version: `1.0.1` (`versionCode 9`). Base commit: `939a281`. These artifacts include uncommitted source changes; the base commit alone does not reproduce them.
- `./gradlew testDebugUnitTest assembleDebug assembleRelease --offline --console=plain` exited 0. **58 unit tests passed** (0 skipped, 0 failures, 0 errors), including four new PCM tests. Release vital lint passed as part of the release build. Compiler annotation and Gradle deprecation warnings were non-blocking.
- Local evidence: `C:/antigravity-proj/ta-duwa/.gradle/recorder-verification.log` and `C:/antigravity-proj/ta-duwa/app/build/reports/tests/testDebugUnitTest/index.html`.

| Artifact | Local path | SHA-256 |
| --- | --- | --- |
| Debug APK | `C:/antigravity-proj/ta-duwa/app/build/outputs/apk/debug/app-debug.apk` | `bee734715f718225fc64d6514b7c78b38d7feb509c0424c2afa992a3d0fd3cb3` |
| Unsigned release APK | `C:/antigravity-proj/ta-duwa/app/build/outputs/apk/release/app-release-unsigned.apk` | `b3c429d4de39c9416d872c5734aa28002661dc24e8748867564bdac70b948a34` |

The release owner should verify the intended distribution version against the last published build and preserve the exact source revision before producing a signed artifact. The checksums above identify only the files currently built, not any later signed or rebuilt APK.

## Changes included

- The recorder retains pending PCM when the AAC encoder is busy, splits input on complete stereo PCM frames, submits only the bytes copied, and bounds retries and end-of-stream waits. It logs the actual video encoder in the game-audio path. No recording defaults or Boost presets were retuned.
- Both manual public TCP tests were removed. Wired networking still works as before; Device Check now reports Ethernet with the generic connected status. Boost's Network Stability, Data Saver exemptions, saved-session restore, and the recorder's Wi-Fi lock were left in place.

## Outstanding checks on the affected phone

Use the actual distributed build when the phone is available. No device measurements were captured for this handoff.

1. **Network and restore smoke test.** Confirm both test controls are absent, Wi-Fi/mobile status still appears, and Ethernet shows `Connected` if wired hardware is available. Apply and verify Network Stability with a known Data Saver baseline and exemptions; confirm Restore Tweaks and auto-restore return the changed settings to baseline on separate runs.
2. **Recording smoke test.** Record MLBB with Balanced 30 and Game Audio. Play the MP4 and verify audible game audio, sync near the start and end, and intact audio in the final active section. Test pause/resume and stopping while paused. A silent track or mute fallback is not a Game Audio pass.
3. **Performance acceptance.** Follow the [MLBB benchmark](mlbb-performance-benchmark.md) and fill in the [results template](mlbb-performance-results-template.csv). Compare game alone, Boost alone, Boost with muted capture, and Boost with game-audio capture. Include the matched 15-minute Boost-only and Boost-plus-audio runs. The proposed recording gate is at most **3% lower median game FPS** and **5% worse p95 frame gap** versus Boost alone, without recurring new hitches or progressive audio drift. If game-surface timing is unavailable, mark performance inconclusive. If Balanced 30 misses, repeat using Lightweight before tuning the defaults.

**Completion:** The implementation and local build verification are complete. Device behavior and FPS impact are not verified. Do not describe recording as having zero gameplay impact.