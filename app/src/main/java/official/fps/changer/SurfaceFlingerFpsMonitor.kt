package official.fps.changer

import kotlin.math.roundToInt

/**
 * Reads the rendered frame cadence for one package from SurfaceFlinger's frame-timestamp ring.
 * This is a read-only Shizuku/ADB-shell query; it never changes another app's settings.
 */
object SurfaceFlingerFpsMonitor {
    private const val MAX_LAYERS_TO_TRY = 2
    private const val COMMAND_TIMEOUT_SECONDS = 4L
    private const val MIN_INTERVAL_NS = 1_000_000L
    private const val MAX_INTERVAL_NS = 1_000_000_000L
    private const val MAX_FRAME_AGE_NS = 1_500_000_000L
    private const val MAX_FUTURE_SKEW_NS = 250_000_000L
    private val packageNamePattern = Regex("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+")

    /** Returns null when SurfaceFlinger does not expose fresh timestamps for this game. */
    fun readFps(packageName: String, mode: Mode = Mode.SHIZUKU): Int? {
        if (!packageNamePattern.matches(packageName)) return null

        val layerDump = Sh.run(
            mode,
            "dumpsys SurfaceFlinger --list",
            timeoutSec = COMMAND_TIMEOUT_SECONDS
        )
        if (!layerDump.ok) return null

        for (layer in candidateLayers(layerDump.out, packageName).take(MAX_LAYERS_TO_TRY)) {
            val latencyDump = Sh.run(
                mode,
                "dumpsys SurfaceFlinger --latency ${shellQuote(layer)}",
                timeoutSec = COMMAND_TIMEOUT_SECONDS
            )
            if (!latencyDump.ok) continue
            parseLatencyDump(latencyDump.out)?.let { return it }
        }
        return null
    }

    /** Orders likely game content surfaces before secondary package-owned layers. */
    fun candidateLayers(layerDump: String, packageName: String): List<String> {
        if (!packageNamePattern.matches(packageName)) return emptyList()
        return layerDump.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && containsPackageToken(it, packageName) }
            .distinct()
            .sortedByDescending { layerPriority(it) }
            .toList()
    }

    /**
     * SurfaceFlinger prints a refresh-period header followed by desired/actual/ready timestamps.
     * Use actual-present timestamps, discard zeros, and average recent intervals so dropped frames
     * lower the readout instead of being hidden by a median or the panel's advertised refresh rate.
     */
    fun parseLatencyDump(dump: String, nowNanos: Long = System.nanoTime()): Int? {
        val timestamps = dump.lineSequence()
            .drop(1) // The first line is the display's nominal refresh period, not a frame.
            .mapNotNull { line ->
                val columns = line.trim().split(Regex("\\s+"))
                columns.getOrNull(1)?.toLongOrNull()?.takeIf { it > 0L }
            }
            .distinct()
            .sorted()
            .toList()

        if (timestamps.size < 4) return null
        val latest = timestamps.last()
        if (latest > nowNanos + MAX_FUTURE_SKEW_NS || nowNanos - latest > MAX_FRAME_AGE_NS) return null

        val recent = timestamps.takeLast(16)
        val intervals = recent.zipWithNext { first, second -> second - first }
            .filter { it in MIN_INTERVAL_NS..MAX_INTERVAL_NS }
        if (intervals.size < 3) return null

        val averageInterval = intervals.average()
        if (averageInterval <= 0.0) return null
        return (1_000_000_000.0 / averageInterval).roundToInt().takeIf { it in 1..1_000 }
    }

    private fun layerPriority(layer: String): Int = when {
        layer.contains("SurfaceView", ignoreCase = true) -> 4
        layer.contains("BLAST", ignoreCase = true) -> 3
        layer.contains("BufferQueue", ignoreCase = true) -> 2
        else -> 1
    }

    private fun containsPackageToken(layer: String, packageName: String): Boolean {
        var searchFrom = 0
        while (searchFrom < layer.length) {
            val start = layer.indexOf(packageName, searchFrom, ignoreCase = true)
            if (start < 0) return false
            val end = start + packageName.length
            val beforeIsPackageChar = start > 0 && isPackageChar(layer[start - 1])
            val afterIsPackageChar = end < layer.length && isPackageChar(layer[end])
            if (!beforeIsPackageChar && !afterIsPackageChar) return true
            searchFrom = start + 1
        }
        return false
    }

    private fun isPackageChar(char: Char): Boolean =
        char.isLetterOrDigit() || char == '_' || char == '.'

    private fun shellQuote(value: String): String = "'${value.replace("'", "'\\''")}'"
}
