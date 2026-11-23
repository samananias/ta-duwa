# TaDuwa (`ph.taduwa.app` — v0.5.0)

**Duwa ta. Play smart.** — *Check your phone, record cleanly, and optionally tune your session with non-root Shizuku controls.*

TaDuwa is a lightweight native Android companion app (Java 17 + Android Framework XML Views) built around launching, checking readiness for, recording, and tuning **Mobile Legends: Bang Bang** (`com.mobile.legends`).

---

## What TaDuwa Is (and Is Not)

To avoid any confusion about how TaDuwa works:

- **No game modification:** Launches *Mobile Legends: Bang Bang* normally via standard Android intents. It never modifies, patches, hooks, or injects into game binaries or APKs.
- **Shizuku is optional (no root needed):** Play Hub, Device Check, Screen/Audio Recording, and the Floating Pop Icon work out of the box without Shizuku.
- **Honest network diagnostics:** The `Run TCP Check` (`1.1.1.1:443`, 3 connections) and 12-probe stability/jitter test measure *local connection latency and jitter* — explicitly **not** Mobile Legends in-game server ping.
- **Realistic network boost scope:** The Network Stability controls reduce *local device interference* (background Wi-Fi/BLE scans, competing background app traffic via Data Saver while keeping MLBB whitelisted, and a `WifiManager.WIFI_MODE_FULL_LOW_LATENCY` lock while actively recording). They cannot override weak Wi-Fi signal, `2.4 GHz` router congestion, or ISP routing.

---

## Key Features (`v0.5.0`)

### 1. Play Hub & Device Check
- **Play Hub:** One-tap **Record & Play** or **Play only** launch actions for *Mobile Legends: Bang Bang* (and screen-only fallback if MLBB isn't installed).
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
- Optional overlay (`SYSTEM_ALERT_WINDOW`) showing compact floating controls over MLBB during or between matches.
- Supports dragging to the bottom-center dismiss target as well as an idle close (`×`) button.

### 4. Optional Shizuku Game Boost & Network Stability Suite
Powered by [Shizuku](https://shizuku.rikka.app/) (`UID 2000` shell via Android Wireless Debugging — no root required) through an isolated AIDL `UserService`:
- **Android Game Mode & Render Scale Profiles:**
  - **Off:** system default
  - **Performance:** Android Performance Game Mode at 100% resolution
  - **Smooth GPU (85%):** Performance mode + 85% render scale
  - **Cooling GPU (75%):** Performance mode + 75% render scale for heavy thermal load
- **Session & Network Controls:**
  - **Quiet heavy background apps:** stops a curated list of heavy third-party background apps (protecting system/input/Shizuku/MLBB packages).
  - **Priority Do Not Disturb on boost** & **Auto-apply when tapping Play in Play Hub**.
  - **Network stability:** turns off background Wi-Fi/BLE always-on scanning and enables Data Saver (`restrict-background`) while keeping MLBB explicitly whitelisted (`restrict-background-whitelist`).
  - **Private DNS (optional):** choose `System`, `1.1.1.1` (`one.one.one.one`), or `Google` (`dns.google`).
- **Maintenance, Diagnostics & Full Reset:**
  - **Pre-Compile MLBB (After Updates)** (`cmd package compile -m speed`), **Read Live Heat & MLBB Frame Stats**, **Run Network Stability & Jitter Test** (12-probe jitter check + Wi-Fi radio frequency/link-speed/TX-retry diagnostics), and one-tap **Reset All Tweaks**.

---

## Tech Stack & Requirements

| Component | Details |
| :--- | :--- |
| **Application ID** | `ph.taduwa.app` |
| **Version** | `0.5.0` (`versionCode 5`) |
| **Android SDK** | `minSdk 29` (Android 10+), `compileSdk 36`, `targetSdk 36` |
| **Language & UI** | Java 17 + Android Framework XML Views (`android.useAndroidX=true`) |
| **Build Tools** | Gradle `9.3.1`, Android Gradle Plugin `8.12.0` |
| **Dependencies** | `dev.rikka.shizuku:api:13.1.5`, `dev.rikka.shizuku:provider:13.1.5`, `junit:junit:4.13.2` (unit tests) |

---

## Permissions Overview

Declared in [`app/src/main/AndroidManifest.xml`](app/src/main/AndroidManifest.xml):

- **`INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE`, `WAKE_LOCK`:** Connectivity state, optional TCP/jitter checks, and keeping `WIFI_MODE_FULL_LOW_LATENCY` / recording wakes active safely.
- **`FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PROJECTION`, `FOREGROUND_SERVICE_MICROPHONE`, `RECORD_AUDIO`:** Required for foreground screen capture and optional game/mic audio capture.
- **`POST_NOTIFICATIONS`:** Foreground recording status notification with pause/resume/stop actions.
- **`SYSTEM_ALERT_WINDOW`:** Optional permission for the Floating Pop Icon overlay.
- **`<queries>`:** Visibility for `com.mobile.legends` and `moe.shizuku.privileged.api`.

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
