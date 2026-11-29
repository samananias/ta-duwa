# Temporary UI handoff

## Launcher detection test

- **Location:** Play Hub, below the Game Boost entry (`btnGameDetection` in `activity_main.xml`).
- **Purpose:** Manually start or stop a read-only monitor for the selected game. The consent dialog guides Usage Access setup; the separate notification shows detection state and provides Stop.
- **Scope:** Internal release prototype. No game, recording, network or DND settings are changed. Do not replace this with a permanent auto-boost control until the signed release passes the phone test and the final experience is approved.