package official.fps.changer

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.TrafficStats
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import kotlin.math.roundToInt

/**
 * Device telemetry for the floating HUD and the home dashboard.
 *
 * Everything here is a read: `/proc/stat`, `ActivityManager.MemoryInfo`, the sticky battery
 * broadcast, `PowerManager` thermal status and [TrafficStats]. Nothing writes to the device,
 * so the HUD can poll freely while a game runs.
 */
object DeviceMetrics {

    data class Snapshot(
        val fps: Int? = null,
        val fpsSource: SurfaceFlingerFpsMonitor.Source? = null,
        val cpuPercent: Int? = null,
        val ramUsedPercent: Int? = null,
        val ramAvailableMb: Int? = null,
        val ramTotalMb: Int? = null,
        val batteryTempC: Float? = null,
        val batteryPercent: Int? = null,
        val thermalStatus: Int = 0,
        val panelHz: Int = 60,
        val frameTimeMs: Float? = null,
        val netKbps: Long? = null,
    ) {
        val thermalLabel: String
            get() = when (thermalStatus) {
                PowerManager.THERMAL_STATUS_NONE -> "Normal"
                PowerManager.THERMAL_STATUS_LIGHT -> "Warm"
                PowerManager.THERMAL_STATUS_MODERATE -> "Hot"
                PowerManager.THERMAL_STATUS_SEVERE -> "Very hot"
                PowerManager.THERMAL_STATUS_CRITICAL,
                PowerManager.THERMAL_STATUS_EMERGENCY,
                PowerManager.THERMAL_STATUS_SHUTDOWN -> "Throttling"
                else -> "—"
            }
    }

    private var prevTotal = 0L
    private var prevIdle = 0L
    private var prevRx = 0L
    private var prevTx = 0L
    private var prevNetAt = 0L

    /**
     * Whether this app can read `/proc/stat` directly.
     *
     * Android 9+ restricts /proc entries for third-party apps on many builds, so once a direct
     * read is refused the count is fetched through the privileged shell instead of paying for a
     * failing file open on every poll. `null` means "not tried yet".
     */
    @Volatile
    private var directProcStat: Boolean? = null

    /**
     * CPU load as a percentage, or null until two samples exist.
     * Call from a background thread: the fallback path runs a shell command.
     */
    fun cpuPercent(): Int? {
        var text: String? = null
        if (directProcStat != false) {
            text = try {
                java.io.File("/proc/stat").readText().also { directProcStat = true }
            } catch (_: Throwable) {
                directProcStat = false
                null
            }
        }
        if (text == null) {
            val result = PrivilegedShell.executeBlocking("cat /proc/stat", timeoutSec = 4)
            text = result.stdout.takeIf { result.ok && it.isNotBlank() }
        }
        val source = text ?: return null
        val line = source.lineSequence().firstOrNull { it.startsWith("cpu ") || it.startsWith("cpu\t") } ?: return null
        val parts = line.trim().split(Regex("\\s+"))
        if (parts.size < 5) return null
        val idle = (parts.getOrNull(4)?.toLongOrNull() ?: 0L) + (parts.getOrNull(5)?.toLongOrNull() ?: 0L)
        val busy = (parts.getOrNull(1)?.toLongOrNull() ?: 0L) +
            (parts.getOrNull(2)?.toLongOrNull() ?: 0L) +
            (parts.getOrNull(3)?.toLongOrNull() ?: 0L) +
            (parts.getOrNull(6)?.toLongOrNull() ?: 0L) +
            (parts.getOrNull(7)?.toLongOrNull() ?: 0L)
        val total = idle + busy
        val dTotal = total - prevTotal
        val dIdle = idle - prevIdle
        prevTotal = total
        prevIdle = idle
        if (dTotal <= 0L || prevTotal <= 0L) return null
        return ((dTotal - dIdle).toDouble() / dTotal.toDouble() * 100.0).roundToInt().coerceIn(0, 100)
    }

    fun ram(context: Context): Triple<Int?, Int?, Int?> = try {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        val totalMb = (info.totalMem / (1024 * 1024)).toInt()
        val availMb = (info.availMem / (1024 * 1024)).toInt()
        val usedPct = if (totalMb > 0) ((totalMb - availMb) * 100 / totalMb) else null
        Triple(usedPct, availMb, totalMb)
    } catch (_: Throwable) {
        Triple(null, null, null)
    }

    fun battery(context: Context): Pair<Float?, Int?> = try {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val temp = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            ?.takeIf { it != Int.MIN_VALUE }
            ?.let { it / 10f }
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0 && scale > 0) level * 100 / scale else null
        temp to pct
    } catch (_: Throwable) {
        null to null
    }

    fun thermalStatus(context: Context): Int = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        try {
            (context.getSystemService(Context.POWER_SERVICE) as PowerManager).currentThermalStatus
        } catch (_: Throwable) {
            PowerManager.THERMAL_STATUS_NONE
        }
    } else {
        PowerManager.THERMAL_STATUS_NONE
    }

    fun panelHz(context: Context): Int = try {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager
        @Suppress("DEPRECATION")
        val display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) context.display else wm.defaultDisplay
        display?.refreshRate?.roundToInt()?.coerceAtLeast(30) ?: 60
    } catch (_: Throwable) {
        60
    }

    fun maxPanelHz(context: Context): Int = try {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager
        @Suppress("DEPRECATION")
        val display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) context.display else wm.defaultDisplay
        display?.supportedModes?.maxOfOrNull { it.refreshRate.roundToInt() } ?: panelHz(context)
    } catch (_: Throwable) {
        panelHz(context)
    }

    /** Combined download+upload throughput in kbit/s, or null on the first call. */
    fun netKbps(): Long? {
        val now = System.currentTimeMillis()
        val rx = TrafficStats.getTotalRxBytes().takeIf { it >= 0 } ?: return null
        val tx = TrafficStats.getTotalTxBytes().takeIf { it >= 0 } ?: return null
        val result = if (prevNetAt > 0L && now > prevNetAt) {
            val deltaBytes = (rx - prevRx) + (tx - prevTx)
            val seconds = (now - prevNetAt) / 1000.0
            if (seconds > 0 && deltaBytes >= 0) ((deltaBytes * 8) / 1000.0 / seconds).toLong() else null
        } else {
            null
        }
        prevRx = rx
        prevTx = tx
        prevNetAt = now
        return result
    }

    fun isWifi(context: Context): Boolean = try {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        @Suppress("DEPRECATION")
        cm.activeNetworkInfo?.type == ConnectivityManager.TYPE_WIFI
    } catch (_: Throwable) {
        false
    }

    /** Everything the HUD needs except the per-game FPS, which comes from Shizuku. */
    fun snapshot(context: Context, panelHz: Int): Snapshot {
        val (used, avail, total) = ram(context)
        val (temp, batteryPct) = battery(context)
        return Snapshot(
            cpuPercent = cpuPercent(),
            ramUsedPercent = used,
            ramAvailableMb = avail,
            ramTotalMb = total,
            batteryTempC = temp,
            batteryPercent = batteryPct,
            thermalStatus = thermalStatus(context),
            panelHz = panelHz,
            netKbps = netKbps(),
        )
    }
}
