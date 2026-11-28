# Game FPS Booster

A Material 3, rootless Android companion for per-game performance requests. The
app uses **Shizuku** by default; root is not required. Its game-only picker
shows app icons, names, and package IDs, excludes system apps, and includes
Roblox and **Mobile Legends: Bang Bang** (`com.mobile.legends`).

## What the app requests

The Booster screen offers FPS targets through **240 FPS**, plus Android Game
Mode resolution scaling. Targets are saved separately for each game. On Android
12+, Game FPS Booster tries Android's per-game custom Game Mode configuration;
if **Prefer performance over battery** is enabled, it first tries to pair the
FPS/resolution request with Android Game Mode Performance, then falls back to
custom Game Mode if needed.

These are requests—not FPS unlocks or guarantees. Android, the game, display
refresh rate, hardware, and thermal conditions remain authoritative. A 240 FPS
target does not make a 60 Hz display or a game capped at 60 FPS render at 240
FPS. Roblox's in-game **Settings → Frame Rate** remains the dependable control;
local Roblox flags may be ignored by current clients.

The performance preference does not change system-wide CPU/GPU clocks, disable
Battery Saver, or override Android thermal management. The app reports thermal
status and **never bypasses or disables overheating protections**. Let the
phone cool if it throttles.

## Game Space

Game Space can show a movable floating bubble over an installed game, auto-apply
the saved request once when a game opens, and provide a manual **Request FPS**
button. It never force-stops a game from the overlay. The monitor is opt-in and
uses Android's local Usage Access events to identify which game is in front.

To enable it, open **Settings → Game Space floating controls** and grant:

1. **Display over other apps** — required for the floating bubble.
2. **Usage Access** — required to detect when a game is foreground.
3. **Notifications** — recommended so Android can show the persistent
   foreground-service notice. Game Space can still run if notification access
   is declined, subject to Android's system behavior.

A foreground notification stays visible while monitoring. Disable Game Space
from Settings to stop monitoring and remove the overlay. Detection and settings
stay on-device; the app does not upload usage history. Android or a device
manufacturer may restrict background services, so Game Space may need to be
re-enabled after a reboot or battery-management action.

## Screens

- **Home:** selected game, device status, and a primary Boost & Play button.
- **Booster:** per-game FPS/resolution requests, Roblox graphics presets, and
  Shizuku actions.
- **Settings:** Game Space permissions and auto-boost, performance preference,
  battery settings, and thermal status.
- **About:** feature and safety limits.

Smooth screen transitions are visual only; they do not increase game
performance by themselves.

## Roblox-specific behavior

Roblox keeps best-effort `ClientAppSettings.json` graphics presets through
Shizuku. The app's Roblox FPS flag may be ignored; use Roblox's native
frame-rate setting. Roblox, Mobile Legends, and their publishers are not
affiliated with this project.

## Build

GitHub Actions builds a debug APK on pushes to this branch. Open the
repository's **Actions → Build APK** run and download the
`GameFPSBooster-debug-apk` artifact.

```bash
gradle assembleDebug
```

## Notes

- Use Shizuku and grant only permissions you understand. Game Space's Usage
  Access and overlay permissions are optional and can be revoked in Android
  Settings.
- The app does not inject into games or edit protected Mobile Legends/other
  game data. Android Game Mode interventions are device- and game-dependent.
- Use at your own risk and follow each game's terms.

## Credits

Rebranded and improved from
[HomuHomu833/RbxFPS](https://github.com/HomuHomu833/RbxFPS) (MIT License,
Copyright © 2026 Lily Ross — see `LICENSE`).
