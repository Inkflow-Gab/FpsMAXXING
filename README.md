# FPS Changer (FpsMAXXING)

An Android companion for Roblox performance tuning. It can write local
`ClientAppSettings.json` graphics overrides through **Root** or
[**Shizuku**](https://github.com/RikkaApps/Shizuku), stop Roblox so it can
re-read local settings, and help you open the phone's display settings.

**Important:** this app cannot force Roblox to render at 120 FPS. The reliable
cap control on Android is Roblox's own **Settings → Frame Rate** menu. The
client may ignore local configuration files, and a high FPS cap is still
limited by the screen, game, hardware, heat, and power-saving settings.

Package: `official.fps.changer` • App name: **FPS Changer**

## Why the old version did not change FPS

The original app only wrote `DFIntTaskSchedulerTargetFps`. Roblox removed that
flag from the player-client allowlist on **29 Sep 2025**, so current builds
silently ignore it. A successful file write therefore does not mean the game
accepted the setting.

FPS Changer still writes that legacy flag for older clients, and offers
**Max FPS**, **Balanced**, and **Keep gfx** presets. The first two request
lower graphics workload through published allowlisted rendering flags
(texture quality, CSG level of detail, grass, MSAA, and graphics quality).
However, Roblox can ignore local `ClientAppSettings.json` on Android, so these
presets are best-effort and are not a frame-rate unlock.

It attempts these file locations:

- `/data/local/tmp/ClientAppSettings.json` (Root or Shizuku)
- `/data/data/com.roblox.client/files/exe/ClientSettings/ClientAppSettings.json` (Root only)

With Root, the app also makes an **experimental** attempt to edit
`FramerateCap` in a `GlobalBasicSettings*.xml` file if one is present. Android's
use of that XML for the cap is undocumented; Roblox may ignore or overwrite
it. Before its first edit, the app saves a `.fpschanger.bak` copy. **Remove**
restores that backup. Treat the in-game setting as authoritative.

## Usage (Shizuku; no root required)

1. Install the APK and start the Shizuku service.
2. Open FPS Changer, leave **Shizuku** selected (it is the default), and grant
   the app permission when Shizuku asks. Root is not required for the shared
   config write or Roblox force-stop.
3. Choose one of the supported FPS options (or **Use my screen's Hz**), then
   select a graphics preset. Tap **Apply & Launch Roblox**.
4. **Inside Roblox:** top-left icon → **Settings → Frame Rate** → choose the
   highest option shown for your device. Also set **Graphics to Manual** and
   lower it to reduce rendering load.
5. In phone **Display settings**, enable 120 Hz / Adaptive if your device
   supports it. Turn off Battery Saver while playing.
6. **Status** prints the shared config file. Root-only private files and the
   experimental XML edit are intentionally skipped in Shizuku mode.

If an older APK reports `process hasn't exited`, update to the newest build.
The earlier Shizuku runner used an unsupported timed-wait call; the new build
uses Shizuku's supported blocking wait with its own timeout handling.

## If Roblox still shows ~20–30 FPS

Check these in order:

- Verify Roblox's **in-game Frame Rate** is set to the highest available option.
- Verify the phone display is actually running at 90/120 Hz; the display
  setting or battery-saving mode can keep it at 60 Hz.
- Turn off Battery Saver, set Roblox Graphics to Manual + low, and test a
  lightweight game while the phone is cool.
- Local JSON flags may be ignored by the current Roblox Android client. If the
  native cap and display are set correctly, game load, thermal throttling, or
  device limits can still keep FPS below the selected cap. This app cannot
  bypass those limits.

## Build

GitHub Actions builds a debug APK (Actions → **Build APK** → **Run workflow**
→ download `FpsChanger-debug-apk`). Locally:

```bash
gradle assembleDebug
```

APK output: `app/build/outputs/apk/debug/`

## Notes

- Roblox controls which local FFlags it accepts and may change the allowlist or
  configuration behavior at any time.
- Modifying Roblox's local files may conflict with Roblox's Terms of Use. Use
  at your own risk. This project is not affiliated with Roblox.

## Credits

Rebranded and improved from
[HomuHomu833/RbxFPS](https://github.com/HomuHomu833/RbxFPS) (MIT License,
Copyright © 2026 Lily Ross — see `LICENSE`).
