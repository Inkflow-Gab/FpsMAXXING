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

### Resize it

The bubble grows from **60% to 180%** of its 78dp base, and everything inside it — the
number, the FPS caption, the progress bar, the live dot and the corner radius — is derived
from the current edge, so the number never overflows the circle. Change it in three places:

- the floating panel: **− / + / slider**
- the app's Home screen: the **Bubble size** slider
- and it is saved, so it survives a reboot

### Zero touch latency

A `TYPE_APPLICATION_OVERLAY` window normally still receives its own input region, which
means the first tap near the bubble can land on the bubble instead of the game. Turn on
**Tap-through bubble** (Home screen, the floating panel, or the notification action) and the
window adds `FLAG_NOT_TOUCHABLE`, taking it out of input dispatch entirely — every touch
goes straight to the game. Turn it back off from the notification or the app when you want
to drag it again.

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
| Kill menu animations | `window/transition/animator_animation_scale 0` — from Game Booster |
| Pin the panel's peak rate | `peak_refresh_rate` + `min_refresh_rate` set to this display's max |
| Stop background Wi-Fi scanning | `wifi_scan_always_enabled 0` |
| Pre-compile this game | `cmd package compile -m speed -f <pkg>` — this package only |
| Trim this game's memory | `am send-trim-memory <pkg> RUNNING_LOW` — asks, never kills |

**Every command is addressed to the selected package.** There is no loop over installed
apps, no wildcard and no empty-argument fallback: a blank or malformed package aborts the
run before a shell is even opened. `BoostController.isValidPackageName` is the single gate,
and it is unit-tested against injection attempts.

### What gets put back

Anything that is not per-package is recorded *before* it is changed and restored when the
session ends:

- Do Not Disturb → previous `zen_mode` value
- Private DNS → previous mode and specifier
- Animation scales → all three previous values
- Peak and min refresh rate → previous values (or deleted if they were never set)
- Background Wi-Fi scanning → previous value
- Frozen apps → `pm enable --user 0`, attempted on root **and** on the Shizuku shell so an
  app cannot stay disabled just because root went away
- The Unfreeze/repair deck row does the same thing on demand, over the curated list, so a
  reinstalled app can still recover a device
- Game Mode → `cmd game reset` + `cmd game mode standard`

Toggling the HUD off, tapping Restore, or stopping the service from its notification all
end the session and run the same restore path.

### Background apps are a denylist, not a sweep

`BackgroundApps` holds a short, conservative list (social, browsers, stores/streaming).
On top of that, a package is skipped if it is the selected game, this app, a system app,
Play services, Shizuku, a keyboard, or a launcher. `BackgroundApps.NEVER_STOP` is
unit-tested to never overlap the kill list.

---

## The ADB command deck

The Booster screen ends with a deck of **~30 tappable commands**, each one the exact ADB
line it will run, shown in the console with the device's own answer. Five groups:

| Group | What is in it |
|---|---|
| Game session | game modes, configs, standard/reset mode, standby buckets, PID + renice |
| Packages | compile (and dry-run), trim memory, `pm path`, package flags |
| System tuning | DNS, DND, Wi-Fi scanning, animation scales, peak refresh rate, read-ahead and swappiness (root) |
| Telemetry | SurfaceFlinger layers and frame stats, `dumpsys gfxinfo`, thermal, CPU load, memory, CPU clusters, device info |
| Unfreeze / repair | re-enable anything this app froze, list disabled packages |

Buttons are disabled with a reason rather than failing on tap: game-scoped rows say *pick
game* until a game is selected, root-only rows say *needs root* without root, and everything
says *needs shell* with no transport at all. No row takes a free-text package name, and the
only loop in the whole deck is the repair pass over the curated freeze list.

---

## The console

Every privileged step is recorded as a structured entry — level, tag, package, the exact
command, and the shell's output — in a 250-entry ring. The Booster screen renders the newest
40 live, the **Full console** button opens the whole thing, and **Share** exports it with the
scope printed on every line so a bug report can prove which package a command was aimed at.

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

A release is cut on purpose, not on every push: run **Actions → Build APK → Run workflow**
with *Publish a public release* ticked. The released APK lives at a plain public link you can
open on your phone:

**https://github.com/Inkflow-Gab/FpsMAXXING/releases/latest**

Tap `FpsMaxxing-debug.apk` under **Assets**. You can also browse every build at
[Releases](https://github.com/Inkflow-Gab/FpsMAXXING/releases).

A normal push still builds, tests and uploads the APK artifact to that run — it just does not
become the public download, so a work-in-progress commit never replaces the link above.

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
validation (including injection attempts), the background-app denylist, per-game plan
storage, the HUD geometry at every scale, the command deck's scoping rules, and Robolectric
runs of every Activity and Service entry point — including the service actions, activity
recreation and the overlay windows inflating outside an Activity.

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
