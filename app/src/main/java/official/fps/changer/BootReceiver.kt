package official.fps.changer

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.core.content.ContextCompat

/**
 * Brings the floating HUD back after a reboot.
 *
 * Only when the user left it switched on, overlay access is still granted, and a game is
 * selected. A boot receiver cannot ask for runtime permissions, so the notification
 * permission and Usage Access are checked here and a missing one simply leaves the HUD off
 * until the app is opened again.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED &&
            intent?.action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) return
        val prefs = context.getSharedPreferences(BoostPreferences.GAME_SPACE_STORE, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(BoostPreferences.KEY_ENABLED, false)) return
        if (!Settings.canDrawOverlays(context)) return
        if (!ForegroundApp.hasUsageAccess(context)) return
        val selected = prefs.getString(BoostPreferences.KEY_SELECTED_PACKAGE, null)
        if (selected.isNullOrBlank() || !BoostController.isValidPackageName(selected)) return
        val service = Intent(context, GameSpaceService::class.java)
        runCatching { ContextCompat.startForegroundService(context, service) }
            .onFailure { prefs.edit().putBoolean(BoostPreferences.KEY_ENABLED, false).apply() }
    }
}
