package official.fps.changer

import android.content.SharedPreferences

/**
 * A per-game boost plan.
 *
 * The plan is stored against one package. Applying it only ever touches that package with
 * per-package Android Game Mode commands; the system-wide extras (Do Not Disturb, Private
 * DNS) are optional, clearly labelled, and are always restored when the session ends.
 */
data class BoostPlan(
    val fps: Int = 60,
    val scale: String = SCALE_OFF,
    /** Send `cmd game set` / `cmd game mode` requests for this game only. */
    val gameMode: Boolean = true,
    /** Try Android's Performance mode before a custom mode. */
    val preferPerformance: Boolean = true,
    /** Silence notification sound/vibration while playing; restored afterwards. */
    val doNotDisturb: Boolean = false,
    /** Stop heavy background apps once when the game starts (never system/GMS/Shizuku). */
    val stopBackgroundApps: Boolean = false,
    /** Root only: temporarily freeze the same apps with `pm disable-user`. */
    val freezeBackgroundApps: Boolean = false,
    /** Point Private DNS at Cloudflare while playing; restored afterwards. */
    val cloudflareDns: Boolean = false,
    /** Hold a PARTIAL_WAKE_LOCK so the CPU stays awake while the game runs. */
    val keepCpuAwake: Boolean = false,
    /** Raise the selected game's process priority with `renice` (root/ADB where allowed). */
    val prioritizeGame: Boolean = false,
    /** Zero the animation scales for snappier menus; restored afterwards. From Game Booster. */
    val disableAnimations: Boolean = false,
    /** Ask Android to hold the panel at its peak rate; vendor-may-ignore, always restored. */
    val maxRefreshRate: Boolean = false,
    /** Background Wi-Fi scanning off — fewer wakeups. From Game Booster. */
    val disableWifiScan: Boolean = false,
    /** AOT-compile the selected game only (`cmd package compile -m speed -f <pkg>`). */
    val compileGame: Boolean = false,
    /** Trim the selected game's background memory once. From Catsmoker's cleaner. */
    val trimGameMemory: Boolean = false,
) {
    companion object {
        const val SCALE_OFF = "disable"
        val FPS_VALUES = listOf(30, 60, 90, 120, 144, 165, 180, 200, 240)
        val SCALE_VALUES = listOf("disable", "0.9", "0.8", "0.7")

        val DEFAULT = BoostPlan()
    }
}

/** Reads and writes [BoostPlan]s without any JSON dependency, one preference key per field. */
object BoostPlanStore {
    private const val FIELD_FPS = "fps"
    private const val FIELD_SCALE = "scale"
    private const val FIELD_GAME_MODE = "game_mode"
    private const val FIELD_PREFER_PERFORMANCE = "prefer_performance"
    private const val FIELD_DND = "dnd"
    private const val FIELD_STOP_BACKGROUND = "stop_background"
    private const val FIELD_FREEZE_BACKGROUND = "freeze_background"
    private const val FIELD_DNS = "dns"
    private const val FIELD_WAKE_LOCK = "wake_lock"
    private const val FIELD_PRIORITIZE = "prioritize"
    private const val FIELD_ANIMATIONS = "animations"
    private const val FIELD_REFRESH = "refresh"
    private const val FIELD_WIFI_SCAN = "wifi_scan"
    private const val FIELD_COMPILE = "compile"
    private const val FIELD_TRIM = "trim"

    fun load(prefs: SharedPreferences, packageName: String): BoostPlan {
        if (packageName.isBlank()) return BoostPlan.DEFAULT
        fun key(field: String) = BoostPreferences.planKey(packageName, field)
        val fallback = BoostPlan.DEFAULT
        val fps = prefs.getInt(key(FIELD_FPS), prefs.getInt(BoostPreferences.fpsKey(packageName), fallback.fps))
            .let { stored ->
                if (stored in BoostPlan.FPS_VALUES) stored
                else BoostPlan.FPS_VALUES.minByOrNull { kotlin.math.abs(it - stored) } ?: fallback.fps
            }
        val scale = prefs.getString(key(FIELD_SCALE), prefs.getString(BoostPreferences.scaleKey(packageName), fallback.scale))
            ?.takeIf { it in BoostPlan.SCALE_VALUES }
            ?: fallback.scale
        return BoostPlan(
            fps = fps,
            scale = scale,
            gameMode = prefs.getBoolean(key(FIELD_GAME_MODE), fallback.gameMode),
            preferPerformance = prefs.getBoolean(key(FIELD_PREFER_PERFORMANCE), fallback.preferPerformance),
            doNotDisturb = prefs.getBoolean(key(FIELD_DND), fallback.doNotDisturb),
            stopBackgroundApps = prefs.getBoolean(key(FIELD_STOP_BACKGROUND), fallback.stopBackgroundApps),
            freezeBackgroundApps = prefs.getBoolean(key(FIELD_FREEZE_BACKGROUND), fallback.freezeBackgroundApps),
            cloudflareDns = prefs.getBoolean(key(FIELD_DNS), fallback.cloudflareDns),
            keepCpuAwake = prefs.getBoolean(key(FIELD_WAKE_LOCK), fallback.keepCpuAwake),
            prioritizeGame = prefs.getBoolean(key(FIELD_PRIORITIZE), fallback.prioritizeGame),
            disableAnimations = prefs.getBoolean(key(FIELD_ANIMATIONS), fallback.disableAnimations),
            maxRefreshRate = prefs.getBoolean(key(FIELD_REFRESH), fallback.maxRefreshRate),
            disableWifiScan = prefs.getBoolean(key(FIELD_WIFI_SCAN), fallback.disableWifiScan),
            compileGame = prefs.getBoolean(key(FIELD_COMPILE), fallback.compileGame),
            trimGameMemory = prefs.getBoolean(key(FIELD_TRIM), fallback.trimGameMemory),
        )
    }

    fun save(prefs: SharedPreferences, packageName: String, plan: BoostPlan) {
        if (packageName.isBlank()) return
        prefs.edit()
            // Keep the legacy keys in sync so older screens and the service agree.
            .putInt(BoostPreferences.fpsKey(packageName), plan.fps)
            .putString(BoostPreferences.scaleKey(packageName), plan.scale)
            .putInt(BoostPreferences.planKey(packageName, FIELD_FPS), plan.fps)
            .putString(BoostPreferences.planKey(packageName, FIELD_SCALE), plan.scale)
            .putBoolean(BoostPreferences.planKey(packageName, FIELD_GAME_MODE), plan.gameMode)
            .putBoolean(BoostPreferences.planKey(packageName, FIELD_PREFER_PERFORMANCE), plan.preferPerformance)
            .putBoolean(BoostPreferences.planKey(packageName, FIELD_DND), plan.doNotDisturb)
            .putBoolean(BoostPreferences.planKey(packageName, FIELD_STOP_BACKGROUND), plan.stopBackgroundApps)
            .putBoolean(BoostPreferences.planKey(packageName, FIELD_FREEZE_BACKGROUND), plan.freezeBackgroundApps)
            .putBoolean(BoostPreferences.planKey(packageName, FIELD_DNS), plan.cloudflareDns)
            .putBoolean(BoostPreferences.planKey(packageName, FIELD_WAKE_LOCK), plan.keepCpuAwake)
            .putBoolean(BoostPreferences.planKey(packageName, FIELD_PRIORITIZE), plan.prioritizeGame)
            .putBoolean(BoostPreferences.planKey(packageName, FIELD_ANIMATIONS), plan.disableAnimations)
            .putBoolean(BoostPreferences.planKey(packageName, FIELD_REFRESH), plan.maxRefreshRate)
            .putBoolean(BoostPreferences.planKey(packageName, FIELD_WIFI_SCAN), plan.disableWifiScan)
            .putBoolean(BoostPreferences.planKey(packageName, FIELD_COMPILE), plan.compileGame)
            .putBoolean(BoostPreferences.planKey(packageName, FIELD_TRIM), plan.trimGameMemory)
            .apply()
    }

    fun reset(prefs: SharedPreferences, packageName: String) {
        if (packageName.isBlank()) return
        val editor = prefs.edit()
            .remove(BoostPreferences.fpsKey(packageName))
            .remove(BoostPreferences.scaleKey(packageName))
        for (field in listOf(
            FIELD_FPS, FIELD_SCALE, FIELD_GAME_MODE, FIELD_PREFER_PERFORMANCE, FIELD_DND,
            FIELD_STOP_BACKGROUND, FIELD_FREEZE_BACKGROUND, FIELD_DNS, FIELD_WAKE_LOCK,
            FIELD_PRIORITIZE, FIELD_ANIMATIONS, FIELD_REFRESH, FIELD_WIFI_SCAN, FIELD_COMPILE,
            FIELD_TRIM
        )) {
            editor.remove(BoostPreferences.planKey(packageName, field))
        }
        editor.apply()
    }
}
