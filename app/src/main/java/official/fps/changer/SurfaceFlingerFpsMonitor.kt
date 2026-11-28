package official.fps.changer

import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Reads the displayed frame rate of one package from SurfaceFlinger.
 *
 * Two read-only ADB-shell channels are tried in order:
 *
 *  1. `dumpsys SurfaceFlinger --timestats` — `averageFPS`/`averageFPS`-adjacent counters and
 *     the `presentToPresent` histogram. This is the frame rate the compositor actually
 *     presented, so it reflects the game rather than this app. The counters are cumulative
 *     until cleared, which is why the service clears them at most once every three seconds
 *     and treats a dump without a layer block as "not available" instead of inventing 0.
 *
 *  2. `dumpsys SurfaceFlinger --list` + `--latency <layer>` — per-layer timestamp ring. Some
 *     builds and vendor ROMs expose this even when timestats is disabled.
 *
 * Nothing is written to the device. Both channels are queries.
 */
object SurfaceFlingerFpsMonitor {

    private const val MAX_LAYERS_TO_TRY = 2
    private const val COMMAND_TIMEOUT_SECONDS = 6L
    private const val MIN_INTERVAL_NS = 1_000_000L
    private const val MAX_INTERVAL_NS = 1_000_000_000L
    private const val MAX_FRAME_AGE_NS = 1_500_000_000L
    private const val MAX_FUTURE_SKEW_NS = 250_000_000L

    private val packageNamePattern = Regex("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+")

    /** How the number was measured, shown in the HUD so it is never implied to be exact. */
    enum class Source { LATENCY, TIMESTATS }

    /**
     * [layer] is the SurfaceFlinger layer the reading came from, when one was resolved.
     * Caching it skips the `--list` scan on the next poll.
     */
    data class Reading(val fps: Int, val source: Source, val layer: String? = null)

    /** FPS only, for callers that do not show the measurement source. */
    fun readFps(packageName: String): Int? = read(packageName)?.fps

    /**
     * Reads the current frame rate for [packageName] using [PrivilegedShell].
     * Returns null when no fresh frame data is exposed for that package.
     */
    fun read(packageName: String, cachedLayer: String? = null): Reading? {
        if (!packageNamePattern.matches(packageName)) return null

        // --latency answers per layer, so it describes the game's own surface instead of the
        // compositor-wide average. It also needs no stats collector to be switched on.
        latencyFps(packageName, cachedLayer)?.let { return it }
        return timestatsFps(packageName)
    }

    // ── Channel 1: timestats ──────────────────────────────────────────────────────

    /** Parses `averageFPS=<n>` values out of a `--timestats -dump` report. */
    fun parseTimestatsFps(dump: String): Int? {
        val matches = Regex("averageFPS\\s*=\\s*([0-9]+(?:\\.[0-9]+)?)").findAll(dump)
            .mapNotNull { it.groupValues.getOrNull(1)?.toFloatOrNull() }
            .toList()
        val best = matches.filter { it >= 1f && it <= 1000f }.maxOrNull() ?: return null
        return best.roundToInt().takeIf { it in 1..1000 }
    }

    /**
     * The `--timestats -dump` output is global, so the per-layer block belonging to
     * [packageName] is located first; if the device does not name layers in the report, the
     * global average is used and marked as such.
     */
    fun timestatsLayerBlock(dump: String, packageName: String): String? {
        // limit = 0 keeps every block (Kotlin rejects Java's -1 "split everywhere" sentinel).
        val blocks = dump.split(Regex("\n(?=layerName|Layer name)"), limit = 0)
        val matching = blocks.firstOrNull { it.contains(packageName, ignoreCase = true) }
        return matching?.takeIf { it.contains("averageFPS") }
    }

    @Volatile
    private var timestatsEnabled = false

    private fun timestatsFps(packageName: String): Reading? {
        if (!timestatsEnabled) {
            // SurfaceFlinger only starts accumulating these counters once the collector is
            // enabled. Nothing about the game changes; it is a display-server counter.
            val enabled = PrivilegedShell.executeBlocking(
                "dumpsys SurfaceFlinger --timestats -clear -enable",
                COMMAND_TIMEOUT_SECONDS
            )
            if (!enabled.ok) return null
            timestatsEnabled = true
            return null
        }
        val dump = PrivilegedShell.executeBlocking("dumpsys SurfaceFlinger --timestats -dump", COMMAND_TIMEOUT_SECONDS)
        if (!dump.ok || dump.stdout.isBlank()) return null
        val block = timestatsLayerBlock(dump.stdout, packageName)
        val parsed = parseTimestatsFps(block ?: dump.stdout) ?: return null
        return Reading(parsed, Source.TIMESTATS)
    }

    // ── Channel 2: --latency ─────────────────────────────────────────────────────

    private fun latencyFps(packageName: String, cachedLayer: String?): Reading? {
        val layers: List<String> = when {
            !cachedLayer.isNullOrBlank() -> listOf(cachedLayer)
            else -> {
                val list = PrivilegedShell.executeBlocking(
                    "dumpsys SurfaceFlinger --list",
                    COMMAND_TIMEOUT_SECONDS
                )
                if (!list.ok) return null
                candidateLayers(list.stdout, packageName)
            }
        }.take(MAX_LAYERS_TO_TRY)

        for (layer in layers) {
            val dump = PrivilegedShell.executeBlocking(
                "dumpsys SurfaceFlinger --latency ${shellQuote(layer)}",
                COMMAND_TIMEOUT_SECONDS
            )
            if (!dump.ok) continue
            parseLatencyDump(dump.stdout)?.let { return Reading(it, Source.LATENCY, layer) }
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
     * SurfaceFlinger prints a refresh-period header followed by desired/actual/ready
     * timestamps. Actual-present timestamps are averaged over the recent window so dropped
     * frames lower the readout instead of being hidden by the panel's advertised rate.
     */
    fun parseLatencyDump(dump: String, nowNanos: Long = System.nanoTime()): Int? {
        val timestamps = dump.lineSequence()
            .drop(1)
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

    /**
     * Converts a global timestats average into the per-package number when the report has no
     * layer names. A global average is higher than any single layer because it includes the
     * system UI compositing, so it is capped at the panel's refresh rate instead of being
     * inflated past what the display can show.
     */
    fun clampToPanel(fps: Int, panelHz: Int): Int = if (panelHz > 0) fps.coerceAtMost(max(panelHz, 30)) else fps

    private fun layerPriority(layer: String): Int = when {
        layer.contains("SurfaceView", ignoreCase = true) -> 4
        layer.contains("BLAST", ignoreCase = true) -> 3
        layer.contains("BufferQueue", ignoreCase = true) -> 2
        else -> 1
    }

    internal fun containsPackageToken(layer: String, packageName: String): Boolean {
        var from = 0
        while (from < layer.length) {
            val start = layer.indexOf(packageName, from, ignoreCase = true)
            if (start < 0) return false
            val end = start + packageName.length
            val beforeIsPackageChar = start > 0 && isPackageChar(layer[start - 1])
            val afterIsPackageChar = end < layer.length && isPackageChar(layer[end])
            if (!beforeIsPackageChar && !afterIsPackageChar) return true
            from = start + 1
        }
        return false
    }

    private fun isPackageChar(char: Char): Boolean =
        char.isLetterOrDigit() || char == '_' || char == '.'

    private fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
}
