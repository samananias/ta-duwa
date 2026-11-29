# TaDuwa (`ph.taduwa.app` — v0.6.1)

**Duwa ta. Play smart.** — *Check your phone, record cleanly, and optionally tune your session with non-root Shizuku controls.*

TaDuwa is a native Android companion app (Java 17 and Android Framework XML Views) for launching installed games, checking device readiness, recording gameplay, and applying optional Game Boost presets.

---

## What TaDuwa Is (and Is Not)

To avoid any confusion about how TaDuwa works:

- **Standard Android launching:** Play Hub starts games through their launcher activities.
- **Shizuku is optional (no root needed):** Play Hub, Device Check, Screen/Audio Recording, and the Floating Pop Icon work out of the box without Shizuku.
- **Honest network diagnostics:** The `Run TCP Check` (`1.1.1.1:443`, 3 connections) and 12-probe stability/jitter test measure *local connection latency and jitter* — explicitly **not** Mobile Legends in-game server ping.
- **Local network controls:** Network Stability limits background Wi-Fi/BLE scans and uses Data Saver with exemptions for the selected game and Keep Alive apps. Recording uses a `WifiManager.WIFI_MODE_FULL_LOW_LATENCY` lock when supported.

---

## Key Features (`v0.6.1`)

### 1. Play Hub & Device Check
- **Play Hub:** Use **+ Add** to choose games from installed launcher apps, then select a game to **Record & Play** or **Play only**. Each game remembers its recording, audio, and Boost settings. Existing Mobile Legends preferences migrate automatically, and screen-only recording is available when the selected game is unavailable.
- **Device Readiness Snapshot:** Live memory headroom, thermal status, display refresh/power saver state, and active network type, plus shortcuts to system **Internet** and **Focus / DND** settings.
- **Optional TCP Handshake Check:** Measures 3-attempt public TCP handshake timing against `1.1.1.1:443`.

### 2. Smart Screen & Internal Game Audio Recorder
- **Recording Modes:**
  - **Smooth 30** *(default)*: locks 720p @ 30 FPS to keep GPU and encoder load conservative.
  - **Auto (60)**: targets 720p @ 60 FPS on devices with `>= 6 GiB` RAM and healthy memory/thermals.
  - **Lightweight**: targets 480p @ 24 FPS (480p @ 30 fallback) to minimize heat and memory pressure.
  - **High FPS** *(experimental opt-in)*: attempts up to 720p @ 120 FPS (with 90/60 fallback) on capable `>= 120 Hz`, `>= 8 GiB` RAM devices with hardware H.264 support.
- **Audio Capture Preferences:** Choose **Game Audio** (Android `AudioPlaybackCapture`, subject to Android/app capture policy), **Mic / Speaker**, or **Mute**.
- **Pause, Resume & Output:** Pause/resume mid-recording (device encoder permitting), save local MP4s under `Movies/TaDuwa`, save screenshots under `Pictures/TaDuwa`, and hold Android's `WIFI_MODE_FULL_LOW_LATENCY` lock while actively recording.

### 3. Floating Pop Icon Overlay
- Optional overlay (`SYSTEM_ALERT_WINDOW`) showing compact floating recording and Restore controls during or between matches.
- Supports dragging to the bottom-center dismiss target as well as an idle close (`×`) button.

### 4. Optional Shizuku Game Boost & Network Stability Suite
Powered by [Shizuku](https://shizuku.rikka.app/) (`UID 2000` shell via Android Wireless Debugging — no root required) through an isolated AIDL `UserService`:
- **Android Game Mode & Render Scale Profiles:**
  - **Off:** restores active tweaks for that game and prevents Play from starting a new boost. You can still apply separately configured network or DND options manually with **Apply Boost Now**.
  - **Performance:** requests Android Performance Game Mode at full resolution
  - **Smooth GPU (85%):** requests Performance mode with 85% render scale
  - **Cooling GPU (75%):** requests Performance mode with 75% render scale
  - TaDuwa applies a Game Mode profile only when it can read and restore the prior mode and overlay on that device. Render scale changes can require a game restart.
- **Session & Network Controls:**
  - **Quiet heavy background apps & Keep Alive:** skips the target game, protected packages, and companion apps you choose when stopping apps from the curated list.
  - **Priority Do Not Disturb on boost** and **Auto-apply when tapping Play in Play Hub** are available per game. Auto-apply requires an opt-in and a profile other than Off.
  - **Restore Tweaks:** the Game Boost screen, Pop Icon, and active notification all set the active game's saved profile to **Off** and restore its pre-boost settings. Automatic restore keeps the saved profile. An incomplete restore keeps a **Restore pending** notification with a retry action until restoration succeeds. TaDuwa retries while it is running and Shizuku is available. If Android stops TaDuwa, reopening it resumes monitoring and recovery.
  - **Auto-restore:** applies after about 60 seconds outside the game's foreground following a detected launch. Recovery restores the prior Game Mode, scan flags, Data Saver, DND and Private DNS settings touched by the session, plus removes only the exemptions TaDuwa added.
  - **Network stability:** turns off background Wi-Fi/BLE scanning and enables Data Saver with exemptions for the selected game and installed Keep Alive apps.
  - **Private DNS (optional):** choose `System`, `1.1.1.1` (`one.one.one.one`), or `Google` (`dns.google`).
- **Maintenance and diagnostics:** **Verify Active Boost** checks live settings for the active session. Game Boost also offers **Pre-Compile Game**, **Read Live Heat & Game Frame Stats**, and **Run Network Stability & Jitter Test**.

---

## Tech Stack & Requirements

| Component | Details |
| :--- | :--- |
| **Application ID** | `ph.taduwa.app` |
| **Version** | `0.6.1` (`versionCode 7`) |
| **Android SDK** | `minSdk 29` (Android 10+), `compileSdk 36`, `targetSdk 36` |
| **Language & UI** | Java 17 + Android Framework XML Views (`android.useAndroidX=true`) |
| **Build Tools** | Gradle `9.3.1`, Android Gradle Plugin `8.12.0` |
| **Dependencies** | `dev.rikka.shizuku:api:13.1.5`, `dev.rikka.shizuku:provider:13.1.5`, `junit:junit:4.13.2` (unit tests) |

---

## Permissions Overview

Declared in [`app/src/main/AndroidManifest.xml`](app/src/main/AndroidManifest.xml):

- **`INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE`, `WAKE_LOCK`:** Connectivity state, optional TCP/jitter checks, and keeping `WIFI_MODE_FULL_LOW_LATENCY` / recording wakes active safely.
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

## Launcher detection prototype (manual release test)

1. Sign and install the release APK using the same signing key as your installed release if upgrading. No ADB is needed.
2. Select an installed game in Play Hub. Keep Shizuku Boost off and tap **Launcher detection test**. Grant TaDuwa Usage Access and allow notifications if prompted. Return and tap the test again, then select **Start monitoring**.
3. Go to the Android Home screen and open the game from its launcher icon. After a few seconds, look for **Game detected in the foreground** in the **Monitoring** notification. Return Home and check that it switches back to waiting. Open a different app and confirm it stays waiting. No **Restore Tweaks** notification should be created by this test.
4. Tap **Stop monitoring** in the notification (or in TaDuwa). Confirm the notification disappears and launching the game again does not restart it. To test permission loss, start another session and revoke Usage Access; monitoring should stop.

The prototype only reads activity events while explicitly running; it does not store or upload usage history or modify game, DND, or network settings. Detection can lag and is not a guarantee that the game is the only visible app in split screen.

## Real-Device Testing Helper (ADB)

### In-game checklist: Mobile Legends only

Select **Mobile Legends: Bang Bang** in Play Hub. You don't need to add or install another game. This pass covers the Mobile Legends preset; switching between games and keeping their presets separate are outside its scope.

1. **Play Hub and recording:** Change a recording or audio preference, leave and reopen TaDuwa, and confirm the Mobile Legends preset kept your choice. Use **Play only** to launch without starting a recording. Then try **Record & Play** with the Floating Pop Icon enabled and allow Android's screen-capture prompt. Pause, resume, and stop a short recording from the icon, then play the saved clip from `Movies/TaDuwa`.
2. **Keep Alive and live verification:** With Shizuku connected, open **Game Boost** for Mobile Legends. Note your original Data Saver setting. With **Network stability** on, pick an installed companion app in **Keep Alive Apps** if you have one, then tap **Apply Boost Now**. Use **Verify Active Boost** to check the active settings and Data Saver exemptions. Keep Alive tells TaDuwa not to stop selected apps and gives them a Data Saver exemption during Network Stability; it doesn't prevent Android itself from closing them.
3. **Quick Restore:** While boost is active, open the Floating Pop Icon during a recording and tap **Restore**. On a separate boosted run, try **Restore Tweaks** in the Game Boost notification (allow notifications if needed). Either action should end the boost and return the settings it changed to their pre-boost values. If a shortcut isn't available, use **Restore Tweaks** in Game Boost.
4. **Auto-restore:** Turn on **Auto-restore after match** and **Auto-apply when tapping Play in Play Hub**, then launch Mobile Legends from TaDuwa. Briefly switch out and return before a minute is up; boost should stay active. Leave the game in the background for about a minute, then check that the boost notification cleared and Data Saver is back to its original setting. This uses foreground detection, not the end-of-match screen. If restore is pending, reconnect Shizuku and reopen TaDuwa.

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

- `app/src/main/java/ph/taduwa/app/` — App activities, recording service, Pop Icon overlay, diagnostics, and Shizuku boost/network managers
- `app/src/main/aidl/ph/taduwa/app/` — `IShizukuBoostService.aidl` interface for the isolated Shizuku `UserService`
- `app/src/main/res/` — Framework XML layouts, drawables, themes, and strings
- `app/src/test/java/ph/taduwa/app/` — JVM unit tests for boost commands, jitter checks, audio pause state, Pop Icon dismiss math, and profile selection
- `scripts/` — PowerShell ADB smoke-test helper (`device-test.ps1`)
- `design/` — UI visual reference mockups and comparison assets
