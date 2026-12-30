# TaDuwa (`ph.taduwa.app` — v1.0.3)

**Duwa ta. Play smart.** — *Launch your games, record gameplay, and optionally tune your session with non-root Shizuku controls.*

TaDuwa is a native Android companion app (Java 17 and Android Framework XML Views) for launching installed games, recording gameplay, and applying optional Game Boost presets.

---

## Live streaming beta

This branch adds manual sharing. The stable 1.0.3 download does not include it. Test with a private audience first. No platform or device is certified.

1. Select an installed game in Play Hub, then **Set up live stream**. Choose YouTube, TikTok LIVE, Twitch, Facebook Live or Restream. Your account must supply a supported RTMPS server and stream key. Use your creator dashboard to set your audience and start or end the event as required. TaDuwa sends to one endpoint. Restream distributes to channels linked there.
2. Choose quality and orientation. Auto tries 720p30 or 480p30. Full HD targets 1080p30 and Ultra targets 1080p60 on supported hardware. Output FPS and game FPS are independent. Start with Tipid on a limited data plan.
3. Game sound is filtered to the selected app and may be blocked. The mic is off until you raise its volume. Voice chat may take the mic. Set both levels to zero for silent video.
4. Allow notifications and Android screen capture. Select the game alone when available. Tap the TaDuwa notification to review the **local still**. Android does not identify your selection to TaDuwa. Whole-screen capture can expose other apps and notifications, including after a correct preview. Stop if unsure.
5. Check the warning and tap **Go live** to authorize sending. Check your provider dashboard. Use the notification to mute or stop. Stream keys are session-only. Screen lock, revoked capture or prolonged congestion can end a stream. Recording and live sharing are mutually exclusive.

During local recording, **Hide** removes the floating icon while recording continues. Use the notification or Play Hub to show it again. Keep notifications enabled.

The live path uses Android MediaProjection and hardware AVC, plus AAC when enabled. [RootEncoder RTMP 2.8.2](https://github.com/pedroSG94/RootEncoder/tree/2.8.2) provides the transport under Apache 2.0. RTMPS hostname verification is enabled. No platform sign-in or saved key is required.

## What TaDuwa Is (and Is Not)

To avoid any confusion about how TaDuwa works:

- **Standard Android launching:** Play Hub starts games through their launcher activities.
- **Shizuku is optional (no root needed):** Play Hub, Screen/Audio Recording, and the Floating Pop Icon work out of the box without Shizuku.

---

## Key Features (`v1.0.3`)

### 1. Play Hub
- **Play Hub:** Use **+ Add** to choose games from installed launcher apps, then select a game to **Record & Play** or **Play only**. Each game remembers its recording, audio, and Boost settings. Optional setup has a four-second budget. If a Boost write is underway, launch waits for it to finish or for a rollback attempt. Existing Mobile Legends preferences migrate automatically, and screen-only recording is available when the selected game is unavailable.

### 2. Smart Screen & Internal Game Audio Recorder
- **Recording Modes:**
  - **Smooth 30** *(default)*: targets up to 720p @ 30 FPS to keep GPU and encoder load conservative.
  - **Auto (60)**: targets 720p @ 60 FPS on devices with `>= 6 GiB` RAM and healthy memory/thermals.
  - Mic and Mute use Android’s recorder-selected encoder and target at most 60 FPS. TaDuwa cannot verify which encoder Android will choose.
  - **Lightweight**: targets 480p @ 24 FPS (480p @ 30 fallback) to minimize heat and memory pressure.
  - **High FPS** *(experimental opt-in with Game Audio)*: attempts up to 720p @ 120 FPS (with 90/60 fallback) on capable `>= 120 Hz`, `>= 8 GiB` RAM devices with hardware H.264 support.
- **Audio Capture Preferences:** Choose **Game Audio** (Android `AudioPlaybackCapture`, subject to Android/app capture policy), **Mic / Speaker**, or **Mute**.
- **Pause, Resume & Output:** Save MP4s under `Movies/TaDuwa` and screenshots under `Pictures/TaDuwa`. Game Audio pause skips samples while capture continues. Recording FPS is a target. A sustained heat warning can suggest Lightweight when you return to the hub.
- **Wi-Fi:** Recording requests Android’s low-latency Wi-Fi lock. Its effect depends on Android foreground rules and device support. It has no effect on cellular data. Play only does not request the lock.

### 3. Floating Pop Icon Overlay
- Optional overlay (`SYSTEM_ALERT_WINDOW`) showing compact floating recording and Restore controls during or between matches.
- Supports dragging to the bottom-center dismiss target as well as an idle close (`×`) button.

### 4. Optional Shizuku Game Boost
Powered by [Shizuku](https://shizuku.rikka.app/) (`UID 2000` shell via Android Wireless Debugging — no root required) through an isolated AIDL `UserService`:
- **Android Game Mode & Render Scale Profiles:**
  - **Off:** keeps the current Android Game Mode settings
  - **Performance:** requests Android Performance Game Mode at full resolution
  - **Smooth GPU (85%):** requests Performance mode with 85% render scale
  - **Cooling GPU (75%):** requests Performance mode with 75% render scale
  - TaDuwa applies a Game Mode profile only when it can read and restore the prior mode and overlay on that device. Render scale changes can require a game restart.
- **Session Controls:**
  - **Apps to close:** Off by default. Choose specific eligible apps per game. Closing an app can interrupt playback and cannot be undone. The target game and listed chat clients are excluded. Keep Alive prevents TaDuwa from closing your selections. It cannot keep an app running.
  - **Launch:** Optional commands share a four-second window with recording startup. Late optional work is skipped. A command already sent to Android can still finish, and recovery can continue. Check the hub on return for the outcome.
  - **Priority Do Not Disturb (preserves existing DND settings) on boost** and **Auto-apply when tapping Play in Play Hub** are available per game. Auto-apply requires a non-Off profile and is opt-in for newly added games. Manual restore sets the game’s profile to Off.
  - **Restore Tweaks:** Use Game Boost, an available Pop Icon or the notification. When notifications are denied, use Restore Tweaks in Game Boost. TaDuwa retries incomplete restores while it is running and Shizuku is available. If Android stops TaDuwa, reopening it resumes monitoring and recovery.
  - **Auto-restore:** restores Game Mode and DND settings changed by the session. A monitoring gap restarts the absence check. Previously saved sessions can still reverse their own scanning, Data Saver, exemption and Private DNS changes.
- **Game maintenance:** verify the active Boost session or pre-compile the selected game.

---

## Tech Stack & Requirements

| Component | Details |
| :--- | :--- |
| **Application ID** | `ph.taduwa.app` |
| **Version** | `1.0.3` (`versionCode 11`) |
| **Android SDK** | `minSdk 29` (Android 10+), `compileSdk 36`, `targetSdk 36` |
| **Language & UI** | Java 17 + Android Framework XML Views (`android.useAndroidX=true`) |
| **Build Tools** | Gradle `9.3.1`, Android Gradle Plugin `8.12.0` |
| **Dependencies** | `dev.rikka.shizuku:api:13.1.5`, `dev.rikka.shizuku:provider:13.1.5`, `junit:junit:4.13.2` (unit tests) |

---

## Permissions Overview

Declared in [`app/src/main/AndroidManifest.xml`](app/src/main/AndroidManifest.xml):

- **`ACCESS_WIFI_STATE`, `WAKE_LOCK`:** support the existing recording Wi-Fi lock.
- **`FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PROJECTION`, `FOREGROUND_SERVICE_MICROPHONE`, `RECORD_AUDIO`:** Required for foreground screen capture and optional game/mic audio capture.
- **`POST_NOTIFICATIONS`:** Recording and Boost notifications with recording controls and Quick Restore.
- **`SYSTEM_ALERT_WINDOW`:** Optional permission for the Floating Pop Icon overlay.
- **`<queries>`:** Visibility for launcher activities, the default Mobile Legends game, and Shizuku.

---

## Build, Test, and Lint (Local Windows)

### Prerequisites
- OpenJDK 17
- Android SDK (`compileSdk 36`) configured in a local `local.properties` file (`sdk.dir=...`, ignored by Git)

### Debug Build, Unit Tests & Lint
```powershell
.\gradlew.bat assembleDebug testDebugUnitTest lintDebug --no-daemon
```

### Release Build (R8 Minified), Unit Tests & Release Lint
```powershell
.\gradlew.bat assembleRelease testDebugUnitTest lintRelease --no-daemon
```

- Debug APK output: `app\build\outputs\apk\debug\app-debug.apk`
- Release APK output: `app\build\outputs\apk\release\app-release-unsigned.apk` (sign locally with your own keystore; keystores and `local.properties` are excluded by `.gitignore`)
- Unit test report: `app\build\reports\tests\testDebugUnitTest\index.html`
- Lint report: `app\build\reports\lint-results-debug.html` (or `lint-results-release.html`)

---

## Real-Device Testing Helper (ADB)

### v1.0.3 in-game checklist: Mobile Legends only

Select **Mobile Legends: Bang Bang** in Play Hub. You don't need to add or install another game. This pass covers the Mobile Legends preset; switching between games and keeping their presets separate are outside its scope.

1. **Play Hub and recording:** Change a recording or audio preference, leave and reopen TaDuwa, and confirm the Mobile Legends preset kept your choice. Use **Play only** to launch without starting a recording. Then try **Record & Play** with the Floating Pop Icon enabled and allow Android's screen-capture prompt. Pause, resume, and stop a short recording from the icon, then play the saved clip from `Movies/TaDuwa`.
2. **Keep Alive and verification:** Select a companion app to exclude from background quieting, apply a boost and verify the active session. Confirm Data Saver and Private DNS remain unchanged.
3. **Quick Restore:** While boost is active, open the Floating Pop Icon during a recording and tap **Restore**. On a separate boosted run, try **Restore Tweaks** in the Game Boost notification (allow notifications if needed). Either action should end the boost and return the settings it changed to their pre-boost values. If a shortcut isn't available, use **Restore Tweaks** in Game Boost.
4. **Auto-restore:** Select a non-Off Boost profile again. Turn on **Restore after leaving game** and **Auto-apply when tapping Play in Play Hub**, then launch Mobile Legends from TaDuwa. Briefly switch out and return before a minute is up; boost should stay active. Leave the game in the background for about a minute, then check that the boost notification cleared and the original Game Mode and DND settings are restored. This uses foreground detection, not the end-of-match screen. If restore is pending, reconnect Shizuku and reopen TaDuwa.

### Mic check with Mobile Legends (unreleased)

Android can give the microphone to game voice chat and send silence to TaDuwa. The recorder checks Android's mic status. It cannot tell whether your voice is loud enough or guarantee that two apps can share the mic.

1. Choose **Mic / Speaker**, allow audio, and start recording with voice chat off. Say "before" aloud.
2. Enable voice chat and say "during". If Android silences TaDuwa, check for one warning, **MIC OFF** on the Pop Icon, and a warning in the recording notification. Video should continue. Check that your teammates can still hear you.
3. Disable voice chat and say "after". If Android restores mic access, the live warning should clear. Pause, resume, then stop and return to TaDuwa. Check for a saved clip warning if Android reported a mic interruption. Play the clip and compare all three phrases.
4. Repeat with voice chat already active before recording. Also check denied audio permission, intentional **Mute**, and **Game Audio**. Only denied permission should trigger the **NO AUDIO** permission warning.

### ADB helper

Connect a physical Android device with **USB Debugging** enabled and accept the RSA prompt:

```powershell
# Check connected device readiness and MLBB installation
.\scripts\device-test.ps1 -Action check

# Install the debug APK built by assembleDebug
.\scripts\device-test.ps1 -Action install

# Pull local recordings from /sdcard/Movies/TaDuwa into device-recordings\
.\scripts\device-test.ps1 -Action pull
```

---

## Project Structure

- `app/src/main/java/ph/taduwa/app/` — App activities, recording service, Pop Icon overlay, and Shizuku boost management
- `app/src/main/aidl/ph/taduwa/app/` — `IShizukuBoostService.aidl` interface for the isolated Shizuku `UserService`
- `app/src/main/res/` — Framework XML layouts, drawables, themes, and strings
- `app/src/test/java/ph/taduwa/app/` — JVM unit tests for boost commands, audio pause state, Pop Icon dismiss math, and profile selection
- `scripts/` — PowerShell ADB smoke-test helper (`device-test.ps1`)
- `design/` — UI visual reference mockups and comparison assets
