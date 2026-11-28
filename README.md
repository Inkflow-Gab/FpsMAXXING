# Game FPS Booster

A rootless Android game performance companion. It uses **Shizuku** by default,
so a rooted phone is not required. It includes Roblox and **Mobile Legends:
Bang Bang** (`com.mobile.legends`) profiles, plus a picker for other installed
launchable apps.

## What the booster can—and cannot—do

There is no universal Android API that forces every game to render at a chosen
FPS. Each game's own frame-rate menu, display refresh rate, game load, thermal
throttling, and power settings remain in control. This app does not inject into
games, edit protected game data, or promise an FPS unlock.

- On **Android 12+**, it requests Android's **Game Mode: Performance** for the
  selected app. This is only applied when the OS and app support that mode; the
  app reports when it is unavailable. **Reset game mode** requests Standard.
- **Roblox:** the app can write best-effort `ClientAppSettings.json` graphics
  overrides. Roblox may ignore local flags; set **Settings → Frame Rate** in
  Roblox itself. Root mode can additionally access private files, but is
  optional.
- **Mobile Legends and other apps:** the app can request Android Game Mode,
  then stop and optionally launch the selected app through Shizuku. It does not
  write Roblox flags or modify MLBB/other game files. Set frame rate and
  graphics inside the game. On Samsung devices, Game Booster's Performance
  option may also help if the phone offers it.

## Features

- Shizuku-first access; no root needed for normal game actions.
- Roblox and Mobile Legends profiles, plus discovery of other installed
  launchable apps.
- Best-effort Android Game Mode performance request and reset, when supported.
- Detects current and maximum display refresh rate, Battery Saver state, and
  Android thermal status.
- Limits the Roblox FPS dropdown to refresh rates supported by the display.
- Opens Android Display settings and shows per-game settings tips.
- For Roblox only: Max FPS / Balanced / Keep graphics presets, shared config
  write, status, and remove actions.

## Usage

1. Start the Shizuku service and open Game FPS Booster.
2. Leave **Shizuku** selected and grant permission when prompted.
3. Select Roblox, Mobile Legends, or another installed app.
4. For Roblox, choose a preset and apply. For Mobile Legends/other apps, use
   **Boost & Launch Game** to request Performance mode if supported, restart,
   and open the app. **Set performance mode** only requests the OS mode.
5. Configure FPS/Graphics inside the game. Check the displayed current/max Hz;
   use **Open display settings** to choose the highest refresh mode available.
   Turn off Battery Saver and let the phone cool if it is throttling.
6. **Reset game mode** returns the selected app to Android's Standard mode when
   the device supports it. **Remove override** is Roblox-only.

## Roblox implementation notes

The original app only wrote `DFIntTaskSchedulerTargetFps`. Roblox removed that
flag from the player-client allowlist on **29 Sep 2025**, so current clients
silently ignore it. The Roblox profile keeps the legacy flag for older clients
and requests lower rendering detail through allowlisted flags, but these are
best-effort. The native in-game **Settings → Frame Rate** menu is authoritative.

The shared path attempted through Shizuku is
`/data/local/tmp/ClientAppSettings.json`. Root mode additionally attempts the
private path and a backed-up experimental `GlobalBasicSettings*.xml` edit.
Android's use of that XML for frame rate is undocumented; do not rely on it.

## Build

GitHub Actions builds a debug APK when this branch is updated. Open the
repository's **Actions → Build APK** run and download the
`GameFPSBooster-debug-apk` artifact. The workflow can also be run manually.

```bash
gradle assembleDebug
```

## Notes

- Roblox, Mobile Legends, and their publishers are not affiliated with this
  project. Game and Android updates can change behavior.
- Modifying game settings may be subject to each game's terms. Use at your own
  risk. The app only uses Shizuku shell operations, Android Game Mode when
  available, and the optional Roblox local configuration paths above.

## Credits

Rebranded and improved from
[HomuHomu833/RbxFPS](https://github.com/HomuHomu833/RbxFPS) (MIT License,
Copyright © 2026 Lily Ross — see `LICENSE`).
