# Game FPS Booster

A rootless Android per-game performance companion. It uses **Shizuku** by
default, so a rooted phone is not required. The game picker lists installed
games only, showing each game's icon, name, and package ID; system apps and
ordinary apps are excluded. Built-in profiles include Roblox and **Mobile
Legends: Bang Bang** (`com.mobile.legends`).

## Per-game controls

On Android 12+, the app tries Android **Game Mode custom configuration** for
the selected game: target FPS and optional resolution downscaling. It activates
that custom mode when supported; if custom mode is unavailable, it may fall
back to Android's Performance mode. The selected FPS and scale are saved
separately per game, and **Reset** clears the Android Game Mode override.

This is best-effort: Android, the game, and the device must support Game Mode
interventions. It cannot unlock FPS that a game does not offer, exceed the
actual display/device capability, or guarantee smoother play. Configure the
in-game FPS/Graphics settings too.

### Thermal safety

The app reports Android's thermal status and Battery Saver state. **It does not
bypass thermal protection.** Thermal bypass is not a safe or reliable Shizuku
feature; defeating the phone's overheating controls can damage the device or
battery. Let the phone cool, disable Battery Saver while playing, and reduce
in-game graphics if it throttles.

### Roblox-specific behavior

Roblox additionally has best-effort `ClientAppSettings.json` graphics presets.
Roblox removed `DFIntTaskSchedulerTargetFps` from its player-client allowlist on
**29 Sep 2025**, so current clients may silently ignore local flags. The native
in-game **Settings → Frame Rate** option is authoritative. Root mode can also
access Roblox's private path and an experimental backed-up XML edit; neither is
required and the XML behavior is undocumented.

### Mobile Legends and other games

The app does not edit protected MLBB or other game files. It uses Android Game
Mode when supported, can stop/relaunch the selected game through Shizuku, and
shows a tailored settings guide. Set the game's own frame rate and graphics
options. Samsung Game Booster's Performance option may also help if available.

## Usage

1. Start Shizuku and grant Game FPS Booster permission.
2. Tap **Choose game**. The dialog shows installed game icons, names, and package
   IDs; it excludes system apps.
3. Pick a target FPS and resolution scale. These preferences are stored per
   selected game and constrained by the display's supported refresh rates.
4. Tap **Boost & Launch Game** to request Android Game Mode, restart, and open
   the game. Use **Set FPS only** to apply the mode without restarting.
5. Set the in-game frame-rate option too. **Reset / Remove** returns Game Mode
   to standard and removes the Roblox local override when Roblox is selected.

The device card reports current/maximum display Hz, Battery Saver, and thermal
status. **Open display settings** opens Android's display page.

## Build

GitHub Actions builds a debug APK when this branch is updated. Open the
repository's **Actions → Build APK** run and download the
`GameFPSBooster-debug-apk` artifact. The workflow can also be run manually.

```bash
gradle assembleDebug
```

## Notes

- Roblox, Mobile Legends, Android, and their publishers are not affiliated
  with this project. Game and system updates can change behavior.
- Use at your own risk and follow each game's terms. The app uses Shizuku shell
  operations, Android Game Mode when available, and optional Roblox local
  configuration paths; it does not inject into games.

## Credits

Rebranded and improved from
[HomuHomu833/RbxFPS](https://github.com/HomuHomu833/RbxFPS) (MIT License,
Copyright © 2026 Lily Ross — see `LICENSE`).
