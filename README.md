# FPSMAXXING

A rootless Android game booster built around **Shizuku** and a **floating FPS HUD**.

Pick one game. FPSMAXXING keeps one boost plan for that game, sends Android Game Mode
requests addressed to that package only, and floats a draggable bubble that shows the
frame rate the game is actually presenting — measured from SurfaceFlinger, not from the
panel's refresh rate.

---

## The floating HUD

A small bubble sits over the game. Its headline number is the **selected game's measured
FPS**:

- `dumpsys SurfaceFlinger --latency <layer>` is read first, because it is per layer and
  therefore describes the game's own surface.
- If that channel has no fresh timestamps, `dumpsys SurfaceFlinger --timestats` is used.
- A thin bar under the number fills against the panel's refresh rate, so 60 FPS on a
  120 Hz screen reads as half. The colour follows the same ratio.
- If neither channel exposes fresh frame data the bubble shows `—`. It never substitutes
  the refresh rate or your target for a measurement.

Tap the bubble for the full panel:

| Row | Source |
|---|---|
| Current FPS + measurement channel | SurfaceFlinger (read-only) |
| Target | the saved plan for this game |
| Frame time | `1000 / FPS` |
| CPU | `/proc/stat`, read directly, no Shizuku needed |
| RAM | `ActivityManager.MemoryInfo` |
| Battery temp | sticky `ACTION_BATTERY_CHANGED` |
| Thermal | `PowerManager.currentThermalStatus` |
| Network | `TrafficStats` delta |

The panel has **Boost** (apply this game's plan) and **Restore** (undo it). The bubble is
draggable and remembers its position. Polling pauses when the screen is off.

Bubble → panel → restore flow is designed so the game is never covered by more UI than you
asked for: the bubble is one tap away from being collapsed again, and the persistent
notification can hide the HUD without stopping the service.

---

## The boost plan (one per game)

| Option | Command / effect |
|---|---|
| Android Game Mode | `cmd game set --mode 2|4 --fps N --downscale X <pkg>` then `cmd game mode performance|custom <pkg>` |
| Prefer Performance | tries `performance` before `custom` |
| Prioritize game | `am set-standby-bucket <pkg> active` |
| Stop heavy background apps | `am force-stop` on a **curated** list only |
| Freeze background apps | `pm disable-user` on the same list, root only |
| Silence notifications | `settings put global zen_mode 1` |
| Low-latency DNS | `settings put global private_dns_specifier one.one.one.one` |
| Keep CPU awake | `PARTIAL_WAKE_LOCK`, held only for the session |

**Every command is addressed to the selected package.** There is no loop over installed
apps, no wildcard and no empty-argument fallback: a blank or malformed package aborts the
run before a shell is even opened. `BoostController.isValidPackageName` is the single gate,
and it is unit-tested against injection attempts.

### What gets put back

Anything that is not per-package is recorded *before* it is changed and restored when the
session ends:

- Do Not Disturb → previous `zen_mode` value
- Private DNS → previous mode and specifier
- Frozen apps → `pm enable --user 0`, attempted on root **and** on the Shizuku shell so an
  app cannot stay disabled just because root went away
- Game Mode → `cmd game reset` + `cmd game mode standard`

Toggling the HUD off, tapping Restore, or stopping the service from its notification all
end the session and run the same restore path.

### Background apps are a denylist, not a sweep

`BackgroundApps` holds a short, conservative list (social, browsers, stores/streaming).
On top of that, a package is skipped if it is the selected game, this app, a system app,
Play services, Shizuku, a keyboard, or a launcher. `BackgroundApps.NEVER_STOP` is
unit-tested to never overlap the kill list.

---

## Safety and honesty

- FPS targets are **requests**. The game's own cap, the panel refresh rate, whether the
  vendor's Game Mode accepts the config, and thermals decide the result.
- Thermal protection is never disabled. The HUD *reports* thermal status; it does not
  override it.
- Other games' files are never edited. The Roblox preset writes one best-effort
  `ClientAppSettings.json` and says so in the Booster screen.
- Every privileged step is written to an on-device **command log** (Booster → Command log)
  so you can audit exactly what ran.

## Permissions

| Permission | Why |
|---|---|
| Shizuku | Runs ADB-shell commands (uid 2000). No root required. |
| Display over other apps | The floating HUD. |
| Usage Access | Knows when the *selected* game is in front. |
| Notifications | The HUD's foreground-service notice. |
| Wake lock | Only if you enable "Keep CPU awake". |

Root is optional. When present, libsu is used as a fallback transport for commands that
need it (freezing apps), and the root probe runs off the main thread.

---

## Download the APK

Every green build publishes its APK to **Releases**, which is a plain public link you can
open on your phone:

**https://github.com/Inkflow-Gab/FpsMAXXING/releases/latest**

Tap `FpsMaxxing-debug.apk` under **Assets**. You can also browse every build at
[Releases](https://github.com/Inkflow-Gab/FpsMAXXING/releases).

The APK is debug-signed, so Android will ask you to allow *Install unknown apps* for
whatever app you download it with. It needs Android 8.0+ (API 26) and Shizuku for the
privileged parts; the floating HUD needs *Display over other apps* and *Usage Access*
(both prompted from Settings → Floating FPS HUD).

## Build it yourself

`Actions → Build APK → Run workflow` on any branch, or locally:

```bash
gradle testDebugUnitTest assembleDebug
```

The CI artifact `FpsMaxxing-debug-apk` is attached to each run, but artifact downloads
require a signed-in GitHub session — use the release link above from a phone.

Unit tests cover the SurfaceFlinger parsers (latency ring + timestats), package-name
validation, the background-app denylist and per-game plan storage.

## Credits

The architecture borrows from two open-source boosters and says so in the About screen:

- [Horizon-25/Game-Booster](https://github.com/Horizon-25/Game-Booster) (MIT) — tiered
  background-app handling, per-session system tweaks that are restored on stop.
- [catsmoker/catsmoker-app](https://github.com/catsmoker/catsmoker-app) (CC BY-NC-SA 4.0) —
  read-only SurfaceFlinger telemetry, draggable HUD positioning math.

Rebranded and improved from [HomuHomu833/RbxFPS](https://github.com/HomuHomu833/RbxFPS)
(MIT, Copyright © 2026 Lily Ross — see `LICENSE`). Roblox, Mobile Legends, Game Booster and
Catsmoker are not affiliated with this project.

Use at your own risk and follow each game's terms.
