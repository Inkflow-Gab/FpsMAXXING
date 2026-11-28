package official.fps.changer

import android.os.Build

/** Sends per-package Android Game Mode requests through Shizuku's ADB-level shell. */
object GameModeController {
    private val packageNamePattern = Regex("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+")

    fun apply(
        packageName: String,
        mode: Mode,
        fps: Int,
        downscale: String,
        preferPerformance: Boolean
    ): ShResult? {
        if (!isValidPackageName(packageName)) return ShResult(false, "Invalid selected game package.")
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        val pkg = shellQuote(packageName)
        val fpsTarget = fps.coerceIn(30, 240)
        val downscaleTarget = downscale.takeIf { it in setOf("disable", "0.9", "0.8", "0.7") } ?: "disable"
        var performanceDetails = ""

        if (preferPerformance) {
            val performanceConfig = Sh.run(
                mode,
                "cmd game set --mode 2 --fps $fpsTarget --downscale $downscaleTarget $pkg"
            )
            if (performanceConfig.ok) {
                val activatePerformance = Sh.run(mode, "cmd game mode performance $pkg")
                if (activatePerformance.ok) {
                    return ShResult(
                        true,
                        "Android Performance mode requested with $fpsTarget FPS/downscale $downscaleTarget settings. " +
                            "Actual performance remains device/game-dependent.\n" +
                            "${performanceConfig.out}\n${activatePerformance.out}"
                    )
                }
                performanceDetails = "Performance mode activation: ${activatePerformance.out}\n"
            } else {
                performanceDetails = "Performance-mode FPS configuration: ${performanceConfig.out}\n"
            }
        }

        val customConfig = Sh.run(
            mode,
            "cmd game set --mode 4 --fps $fpsTarget --downscale $downscaleTarget $pkg"
        )
        if (customConfig.ok) {
            val activateCustom = Sh.run(mode, "cmd game mode custom $pkg")
            if (activateCustom.ok) {
                return ShResult(
                    true,
                    "Custom Game Mode requested ($fpsTarget FPS, downscale $downscaleTarget).\n" +
                        performanceDetails + "${customConfig.out}\n${activateCustom.out}"
                )
            }
            performanceDetails += "Custom mode activation: ${activateCustom.out}\n"
        } else {
            performanceDetails += "Custom FPS/resolution configuration: ${customConfig.out}\n"
        }

        if (preferPerformance) {
            val fallbackPerformance = Sh.run(mode, "cmd game mode performance $pkg")
            if (fallbackPerformance.ok) {
                return ShResult(
                    true,
                    "Only Android Performance mode was accepted; the requested FPS is not confirmed.\n" +
                        performanceDetails + fallbackPerformance.out
                )
            }
            performanceDetails += "Performance mode: ${fallbackPerformance.out}"
        }
        return ShResult(false, "Android Game Mode request unavailable for this app/device.\n$performanceDetails")
    }

    fun reset(packageName: String, mode: Mode): ShResult? {
        if (!isValidPackageName(packageName)) return ShResult(false, "Invalid selected game package.")
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        val pkg = shellQuote(packageName)
        val config = Sh.run(mode, "cmd game reset $pkg")
        val standard = Sh.run(mode, "cmd game mode standard $pkg")
        return ShResult(
            config.ok && standard.ok,
            "Reset custom override:\n${config.out}\nStandard mode:\n${standard.out}"
        )
    }

    private fun isValidPackageName(value: String): Boolean = packageNamePattern.matches(value)

    private fun shellQuote(value: String): String = "'${value.replace("'", "'\\''")}'"
}
