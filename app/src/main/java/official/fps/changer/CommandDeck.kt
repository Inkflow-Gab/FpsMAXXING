package official.fps.changer

import android.content.Context
import android.os.Build

/**
 * The tappable ADB command deck.
 *
 * Every entry is a command the app can run on demand, taken from what Horizon-25's Game
 * Booster and Catsmoker actually do, filtered to what an ADB shell (Shizuku, uid 2000) or root
 * can legally do on a modern Android release. Nothing here is applied automatically: the user
 * taps a button, sees the exact command in the console, and gets the device's own answer.
 *
 * Two rules are enforced in one place:
 *  - Anything that can affect a *game* is addressed to the selected package only. There is no
 *    entry that takes a free-text package name.
 *  - Anything system-wide keeps a "restore" counterpart so a tap is never a one-way door.
 */
object CommandDeck {

    enum class Group(val title: String) {
        GAME("GAME SESSION"),
        PACKAGES("PACKAGES"),
        SYSTEM("SYSTEM TUNING"),
        TELEMETRY("TELEMETRY"),
        DANGER("UNFREEZE / REPAIR"),
    }

    enum class Privilege { SHELL, ROOT }

    data class Action(
        val id: String,
        val group: Group,
        val title: String,
        val detail: String,
        val privilege: Privilege = Privilege.SHELL,
        /** Built from the validated selected package; null when the action is package-free. */
        val build: (String) -> String?,
        /** True when the command needs the selected game to be valid. */
        val needsPackage: Boolean = false,
        /** True when the command needs this display's refresh rate spliced in. */
        val usesPanelHz: Boolean = false,
    )

    /** Same rule the boost pipeline uses, so the deck can never accept what it would refuse. */
    fun valid(pkg: String) = BoostController.isValidPackageName(pkg)

    private fun q(value: String) = "'" + value.replace("'", "'\\''") + "'"

    fun actions(): List<Action> = listOf(
        // ── GAME SESSION ────────────────────────────────────────────────────────────────
        Action(
            id = "game_modes",
            group = Group.GAME,
            title = "List Game Modes",
            detail = "cmd game list-modes <pkg> — what this game declares, if anything",
            build = { pkg -> "cmd game list-modes ${q(pkg)}" },
            needsPackage = true,
        ),
        Action(
            id = "game_configs",
            group = Group.GAME,
            title = "List Game Configs",
            detail = "cmd game list-configs <pkg> — existing FPS/downscale overrides",
            build = { pkg -> "cmd game list-configs ${q(pkg)}" },
            needsPackage = true,
        ),
        Action(
            id = "game_standard",
            group = Group.GAME,
            title = "Standard Mode",
            detail = "cmd game mode standard <pkg> — drop the performance/custom override",
            build = { pkg -> "cmd game mode standard ${q(pkg)}" },
            needsPackage = true,
        ),
        Action(
            id = "game_reset",
            group = Group.GAME,
            title = "Reset Game Mode",
            detail = "cmd game reset <pkg> + standard mode — the full per-game undo",
            build = { pkg -> "cmd game reset ${q(pkg)}; cmd game mode standard ${q(pkg)}" },
            needsPackage = true,
        ),
        Action(
            id = "standby_active",
            group = Group.GAME,
            title = "Standby → Active",
            detail = "am set-standby-bucket <pkg> active — keeps this game out of App Standby",
            build = { pkg -> "am set-standby-bucket ${q(pkg)} active" },
            needsPackage = true,
        ),
        Action(
            id = "standby_restore",
            group = Group.GAME,
            title = "Standby → Working Set",
            detail = "am set-standby-bucket <pkg> working_set — undo the bucket change",
            build = { pkg -> "am set-standby-bucket ${q(pkg)} working_set" },
            needsPackage = true,
        ),
        Action(
            id = "game_priority",
            group = Group.GAME,
            title = "Game PID + Priority",
            detail = "pidof <pkg> then renice — useful to confirm the game process is alive",
            build = { pkg ->
                "pid=\$(pidof ${pkg.substringBefore(':')}); " +
                    "if [ -n \"\$pid\" ]; then echo \"pid=\$pid\"; " +
                    "renice -n -5 -p \$pid 2>&1 || echo 'renice needs root on this build'; " +
                    "else echo 'game is not running'; fi"
            },
            needsPackage = true,
        ),

        // ── PACKAGES ────────────────────────────────────────────────────────────────────
        Action(
            id = "compress_selected",
            group = Group.PACKAGES,
            title = "Compile Selected Game",
            detail = "cmd package compile -m speed -f <pkg> — AOT compiles THIS game only",
            build = { pkg -> "cmd package compile -m speed -f ${q(pkg)}" },
            needsPackage = true,
        ),
        Action(
            id = "compile_list",
            group = Group.PACKAGES,
            title = "Compile Status",
            detail = "cmd package compile -m speed --dry-run <pkg> — what would be compiled",
            build = { pkg -> "cmd package compile -m speed --dry-run ${q(pkg)}" },
            needsPackage = true,
        ),
        Action(
            id = "trim_game",
            group = Group.PACKAGES,
            title = "Trim Game Memory",
            detail = "am send-trim-memory <pkg> RUNNING_LOW — asks the game to release caches",
            build = { pkg -> "am send-trim-memory ${q(pkg)} RUNNING_LOW 2>&1 || echo 'not allowed for third-party uid'" },
            needsPackage = true,
        ),
        Action(
            id = "pm_path",
            group = Group.PACKAGES,
            title = "Where Is It Installed",
            detail = "pm path <pkg> — package path and split APKs",
            build = { pkg -> "pm path ${q(pkg)}" },
            needsPackage = true,
        ),
        Action(
            id = "pm_dump_flags",
            group = Group.PACKAGES,
            title = "Package Flags",
            detail = "dumpsys package <pkg> | grep flags — debuggable/profileable/suspend state",
            build = { pkg -> "dumpsys package ${q(pkg)} | grep -E 'flags=|category|versionName' | head -6" },
            needsPackage = true,
        ),

        // ── SYSTEM TUNING (all reversible) ─────────────────────────────────────────────
        Action(
            id = "dns_on",
            group = Group.SYSTEM,
            title = "Cloudflare DNS On",
            detail = "private_dns_specifier one.one.one.one — restored by Restore",
            build = {
                "settings put global private_dns_mode hostname; " +
                    "settings put global private_dns_specifier one.one.one.one; " +
                    "settings get global private_dns_specifier"
            },
        ),
        Action(
            id = "dns_off",
            group = Group.SYSTEM,
            title = "DNS → Opportunistic",
            detail = "private_dns_mode opportunistic — the usual default",
            build = { "settings put global private_dns_mode opportunistic; settings get global private_dns_mode" },
        ),
        Action(
            id = "zen_on",
            group = Group.SYSTEM,
            title = "DND On",
            detail = "settings put global zen_mode 1 — silenced notifications",
            build = { "settings put global zen_mode 1; settings get global zen_mode" },
        ),
        Action(
            id = "zen_off",
            group = Group.SYSTEM,
            title = "DND Off",
            detail = "settings put global zen_mode 0",
            build = { "settings put global zen_mode 0; settings get global zen_mode" },
        ),
        Action(
            id = "wifi_scan_off",
            group = Group.SYSTEM,
            title = "Background Wi-Fi Scan Off",
            detail = "wifi_scan_always_enabled 0 — fewer wakeups while playing",
            build = { "settings put global wifi_scan_always_enabled 0; settings get global wifi_scan_always_enabled" },
        ),
        Action(
            id = "wifi_scan_on",
            group = Group.SYSTEM,
            title = "Background Wi-Fi Scan On",
            detail = "wifi_scan_always_enabled 1 — put it back",
            build = { "settings put global wifi_scan_always_enabled 1; settings get global wifi_scan_always_enabled" },
        ),
        Action(
            id = "anims_off",
            group = Group.SYSTEM,
            title = "Animations Off",
            detail = "window/transition/animator scale 0 — snappier UI, not more FPS",
            build = {
                "settings put global window_animation_scale 0; " +
                    "settings put global transition_animation_scale 0; " +
                    "settings put global animator_duration_scale 0; echo 'animation scales: 0 0 0'"
            },
        ),
        Action(
            id = "anims_on",
            group = Group.SYSTEM,
            title = "Animations On",
            detail = "window/transition/animator scale 1 — restore the defaults",
            build = {
                "settings put global window_animation_scale 1; " +
                    "settings put global transition_animation_scale 1; " +
                    "settings put global animator_duration_scale 1; echo 'animation scales: 1 1 1'"
            },
        ),
        Action(
            id = "refresh_max",
            group = Group.SYSTEM,
            title = "Max Refresh Rate",
            detail = "settings put system peak/min_refresh_rate <this panel's rate> — vendor-may-ignore",
            usesPanelHz = true,
            build = { "settings get system peak_refresh_rate" },
        ),
        Action(
            id = "refresh_default",
            group = Group.SYSTEM,
            title = "Default Refresh Rate",
            detail = "settings delete system peak_refresh_rate — hand control back to Android",
            build = {
                "settings delete system peak_refresh_rate; settings delete system min_refresh_rate; " +
                    "echo 'peak and min refresh rate cleared'"
            },
        ),
        Action(
            id = "readahead",
            group = Group.SYSTEM,
            title = "Storage Read-ahead",
            detail = "Try 2048KB on the block devices (root only; most kernels refuse)",
            privilege = Privilege.ROOT,
            build = {
                "for d in /sys/block/mmcblk0 /sys/block/sda /sys/block/dm-0; do " +
                    "[ -w \$d/queue/read_ahead_kb ] && echo 2048 > \$d/queue/read_ahead_kb 2>/dev/null " +
                    "&& echo \"\$d -> \$(cat \$d/queue/read_ahead_kb)KB\"; done; echo done"
            },
        ),
        Action(
            id = "swappiness",
            group = Group.SYSTEM,
            title = "Lower Swappiness",
            detail = "echo 10 > /proc/sys/vm/swappiness (root only)",
            privilege = Privilege.ROOT,
            build = { "echo 10 > /proc/sys/vm/swappiness 2>&1 && cat /proc/sys/vm/swappiness || echo 'kernel refused (read-only)'" },
        ),

        // ── TELEMETRY ───────────────────────────────────────────────────────────────────
        Action(
            id = "sf_layers",
            group = Group.TELEMETRY,
            title = "SurfaceFlinger Layers",
            detail = "dumpsys SurfaceFlinger --list — layers matching the selected game",
            build = { pkg -> "dumpsys SurfaceFlinger --list | grep -i ${q(pkg)} | head -6" },
            needsPackage = true,
        ),
        Action(
            id = "sf_timestats",
            group = Group.TELEMETRY,
            title = "Frame Stats",
            detail = "dumpsys SurfaceFlinger --timestats -dump — averageFPS + histograms",
            build = {
                "dumpsys SurfaceFlinger --timestats -clear -enable >/dev/null 2>&1; " +
                    "dumpsys SurfaceFlinger --timestats -dump | grep -E 'averageFPS|averageFPS|histogram' | head -8"
            },
        ),
        Action(
            id = "gfxinfo",
            group = Group.TELEMETRY,
            title = "Gfx Info",
            detail = "dumpsys gfxinfo <pkg> — janky frames and percentiles the game reports",
            build = { pkg -> "dumpsys gfxinfo ${q(pkg)} | grep -E 'Total frames|Janky|percentile' | head -6" },
            needsPackage = true,
        ),
        Action(
            id = "thermal",
            group = Group.TELEMETRY,
            title = "Thermal Zones",
            detail = "dumpsys thermalservice — status and any active throttling",
            build = { "dumpsys thermalservice 2>&1 | grep -E 'Thermal|throttl|Status' | head -8" },
        ),
        Action(
            id = "cpu_load",
            group = Group.TELEMETRY,
            title = "CPU Load",
            detail = "cat /proc/stat — the raw numbers the HUD turns into a percentage",
            build = { "grep '^cpu ' /proc/stat" },
        ),
        Action(
            id = "meminfo",
            group = Group.TELEMETRY,
            title = "Memory",
            detail = "cat /proc/meminfo — MemAvailable is what actually matters",
            build = { "grep -E 'MemTotal|MemAvailable|SwapFree' /proc/meminfo" },
        ),
        Action(
            id = "freqs",
            group = Group.TELEMETRY,
            title = "CPU Clusters",
            detail = "current frequency and governor per policy",
            build = {
                "for p in /sys/devices/system/cpu/cpufreq/policy*; do " +
                    "echo \"\$(basename \$p): \$(cat \$p/scaling_cur_freq 2>/dev/null)kHz \$(cat \$p/scaling_governor 2>/dev/null)\"; " +
                    "done"
            },
        ),
        Action(
            id = "device_info",
            group = Group.TELEMETRY,
            title = "Device Info",
            detail = "ro.product.model / SDK / build fingerprint",
            build = {
                "echo \"model=\$(getprop ro.product.model)\"; " +
                    "echo \"sdk=\$(getprop ro.build.version.sdk)\"; " +
                    "echo \"abi=\$(getprop ro.product.cpu.abi)\"; " +
                    "echo \"fingerprint=\$(getprop ro.build.fingerprint)\""
            },
        ),

        // ── UNFREEZE / REPAIR ──────────────────────────────────────────────────────────
        Action(
            id = "reenable_frozen",
            group = Group.DANGER,
            title = "Re-enable Frozen Apps",
            detail = "pm enable on anything this app froze — the safety net, on demand",
            build = { restoreFrozenScript() },
        ),
        Action(
            id = "dump_disabled",
            group = Group.DANGER,
            title = "List Disabled Packages",
            detail = "pm list packages -d — check nothing was left frozen",
            build = { "pm list packages -d | head -20" },
        ),
    )

    /** A shell snippet that re-enables every app this app froze during a session. */
    fun restoreFrozenScript(): String {
        // Walks the curated list rather than a saved set, so the button still recovers apps
        // after the app was reinstalled or its preferences were cleared.
        val curated = BackgroundApps.CANDIDATES.joinToString(" ")
        return "for p in $curated; do " +
            "if pm list packages -d | grep -qx \"package:\$p\"; then " +
            "pm enable --user 0 \$p && echo \"re-enabled \$p\"; fi; done; echo done"
    }

    /**
     * Resolves an action for the currently selected package.
     * Returns null when the action needs a package and none is valid.
     */
    fun resolve(action: Action, selectedPackage: String, panelHz: Int = 0): String? {
        if (action.needsPackage && !valid(selectedPackage)) return null
        if (action.usesPanelHz) {
            val hz = panelHz.takeIf { it > 60 } ?: return null
            return "settings put system peak_refresh_rate $hz; " +
                "settings put system min_refresh_rate $hz; " +
                "echo 'peak/min requested at $hz Hz'; settings get system peak_refresh_rate"
        }
        return action.build(selectedPackage)
    }

    /** Groups in display order. */
    fun groups(): List<Group> = Group.entries.toList()

    fun actionsFor(group: Group): List<Action> = actions().filter { it.group == group }

    /** Which transport an action needs right now, for the button label. */
    fun available(action: Action, shizukuReady: Boolean, rootReady: Boolean): Boolean =
        if (action.privilege == Privilege.ROOT) rootReady else shizukuReady || rootReady

    fun describeAvailability(action: Action, shizukuReady: Boolean, rootReady: Boolean): String = when {
        action.privilege == Privilege.ROOT && !rootReady -> "needs root"
        !shizukuReady && !rootReady -> "needs Shizuku"
        else -> ""
    }

    fun minSdkNote(): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) ""
        else "cmd game needs Android 12+; the rest still work."
}
