package official.fps.changer

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import android.os.Process

/**
 * Foreground app detection for Game Space.
 *
 * Uses [UsageStatsManager] events (Usage Access), which is the only public API that reports
 * another app coming to the front without polling `dumpsys` every second. The cached
 * [lastForeground] is updated incrementally so the common case costs one small event query.
 */
object ForegroundApp {

    private val eventCursor = HashMap<String, Long>()
    private val observed = HashMap<String, String?>()
    private val bootstrapped = HashMap<String, Boolean>()

    fun hasUsageAccess(context: Context): Boolean = try {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        appOps.checkOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            context.packageName
        ) == AppOpsManager.MODE_ALLOWED
    } catch (_: Throwable) {
        false
    }

    fun current(context: Context): String? {
        val manager = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return null
        val now = System.currentTimeMillis()
        val key = context.packageName
        val alreadyBootstrapped = bootstrapped[key] == true
        val since = if (alreadyBootstrapped) {
            ((eventCursor[key] ?: now) - 1_500L).coerceAtLeast(now - 12_000L)
        } else {
            (now - 30_000L).coerceAtLeast(0L)
        }
        return try {
            val events = manager.queryEvents(since, now)
            val event = UsageEvents.Event()
            var last: String? = observed[key]
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                val pkg = event.packageName ?: continue
                when {
                    isForegroundEvent(event.eventType) -> last = pkg
                    isBackgroundEvent(event.eventType) && last == pkg -> last = null
                }
            }
            observed[key] = last
            eventCursor[key] = now
            bootstrapped[key] = true
            last
        } catch (_: SecurityException) {
            eventCursor[key] = now
            bootstrapped[key] = true
            observed[key]
        } catch (_: Throwable) {
            eventCursor[key] = now
            bootstrapped[key] = true
            observed[key]
        }
    }

    fun reset(context: Context) {
        val key = context.packageName
        eventCursor[key] = System.currentTimeMillis()
        observed[key] = null
        bootstrapped[key] = false
    }

    private fun isForegroundEvent(type: Int): Boolean =
        type == UsageEvents.Event.MOVE_TO_FOREGROUND ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && type == UsageEvents.Event.ACTIVITY_RESUMED)

    private fun isBackgroundEvent(type: Int): Boolean =
        type == UsageEvents.Event.MOVE_TO_BACKGROUND ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                (type == UsageEvents.Event.ACTIVITY_PAUSED || type == UsageEvents.Event.ACTIVITY_STOPPED))
}
