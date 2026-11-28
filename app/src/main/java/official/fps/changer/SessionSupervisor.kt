package official.fps.changer

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log

/**
 * The one owner of "a game is in front, a boost is live".
 *
 * History of this file: the previous version polled `UsageStatsManager` from a
 * HandlerThread and handed a foreground package to the overlay, which is why it could only
 * tell you a game was open. The session here is explicit: the tracked game is the package the
 * user selected, and it stays tracked until the user ends it or Android reports it gone for a
 * while. Every system-wide change made for the session lives in
 * [BoostPreferences.GAME_SPACE_STORE] so [end] can always undo it.
 */
object SessionSupervisor {
    private const val TAG = "SessionSupervisor"
    private const val WATCH_INTERVAL_MS = 1_500L
    private const val ABSENT_TICKS_BEFORE_END = 4

    interface Listener {
        fun onSessionChanged(packageName: String?, active: Boolean)
        fun onForegroundPackage(packageName: String?)
    }

    @Volatile
    private var running = false
    @Volatile
    var activePackage: String? = null
        private set

    private var handler: Handler? = null
    private var listener: Listener? = null
    private var context: Context? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var absentTicks = 0
    private var lastFrameSignature: String? = null

    fun isActive(): Boolean = activePackage != null

    fun start(context: Context, listener: Listener?) {
        if (running) {
            this.listener = listener
            return
        }
        this.context = context.applicationContext
        this.listener = listener
        running = true
        absentTicks = 0
        handler = Handler(Looper.getMainLooper()).also { h ->
            h.postDelayed(watch, WATCH_INTERVAL_MS)
        }
        // Re-attach to a session that survived a process restart.
        val prefs = prefs(context)
        if (prefs.getBoolean(BoostPreferences.KEY_SESSION_ACTIVE, false)) {
            activePackage = prefs.getString(BoostPreferences.KEY_SESSION_PACKAGE, null)
        }
        Log.d(TAG, "started, active=$activePackage")
    }

    fun stop() {
        running = false
        handler?.removeCallbacksAndMessages(null)
        handler = null
        releaseWakeLock()
        listener = null
    }

    /** Begins (or refreshes) the session for [packageName]. Must be called on the main thread. */
    fun begin(context: Context, packageName: String, keepAwake: Boolean, listener: Listener?) {
        if (!BoostController.isValidPackageName(packageName)) return
        // A session can start from the activity (Boost & Play) before the HUD service has
        // ever been created, so the first caller supplies the context.
        if (this.context == null) this.context = context.applicationContext
        activePackage = packageName
        if (listener != null) this.listener = listener
        absentTicks = 0
        val ctx = this.context ?: return
        prefs(ctx).edit()
            .putBoolean(BoostPreferences.KEY_SESSION_ACTIVE, true)
            .putString(BoostPreferences.KEY_SESSION_PACKAGE, packageName)
            .putLong(BoostPreferences.KEY_SESSION_STARTED_AT, System.currentTimeMillis())
            .apply()
        if (keepAwake) acquireWakeLock() else releaseWakeLock()
        listener?.onSessionChanged(packageName, true)
        if (!running) start(ctx, listener)
    }

    /** Ends the session and restores every system change it made. */
    fun end(context: Context, listener: Listener?, then: (() -> Unit)? = null) {
        val pkg = activePackage
        val prefs = prefs(context)
        val stoppedApps = prefs.getStringSet(BoostPreferences.KEY_SESSION_STOPPED_APPS, emptySet()).orEmpty()
        val savedZen = prefs.getString(BoostPreferences.KEY_SESSION_SAVED_ZEN, null)
        val savedDnsMode = prefs.getString(BoostPreferences.KEY_SESSION_SAVED_DNS_MODE, null)
        val savedDnsHost = prefs.getString(BoostPreferences.KEY_SESSION_SAVED_DNS_SPECIFIER, null)

        activePackage = null
        releaseWakeLock()
        prefs.edit()
            .putBoolean(BoostPreferences.KEY_SESSION_ACTIVE, false)
            .remove(BoostPreferences.KEY_SESSION_PACKAGE)
            .apply()

        Thread {

            if (!pkg.isNullOrBlank() && BoostController.isValidPackageName(pkg) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PrivilegedShell.executeBlocking("cmd game reset ${BoostController.shellQuote(pkg)}")
                PrivilegedShell.executeBlocking("cmd game mode standard ${BoostController.shellQuote(pkg)}")
            }
            if (savedZen != null) {
                val value = savedZen.trim().toIntOrNull()?.coerceIn(0, 5) ?: 0
                PrivilegedShell.executeBlocking("settings put global zen_mode $value")
            }
            if (savedDnsMode != null) {
                val mode = savedDnsMode.trim().takeIf { it in setOf("off", "opportunistic", "hostname") } ?: "opportunistic"
                PrivilegedShell.executeBlocking("settings put global private_dns_mode $mode")
                val host = savedDnsHost?.trim().orEmpty()
                if (host.isEmpty() || host == "null") {
                    PrivilegedShell.executeBlocking("settings delete global private_dns_specifier")
                } else {
                    PrivilegedShell.executeBlocking("settings put global private_dns_specifier ${BoostController.shellQuote(host)}")
                }
            }
            if (stoppedApps.isNotEmpty()) {
                for (app in stoppedApps) {
                    if (BoostController.isValidPackageName(app)) {
                        // preferRoot escalates only when root is actually cached as available;
                        // otherwise the Shizuku shell gets the same attempt, so an app can
                        // never stay frozen just because root disappeared mid-session.
                        PrivilegedShell.executeBlocking(
                            "pm enable --user 0 $app",
                            10,
                            PrivilegedShell.Transport.ROOT
                        )
                    }
                }
            }
            prefs.edit()
                .remove(BoostPreferences.KEY_SESSION_SAVED_ZEN)
                .remove(BoostPreferences.KEY_SESSION_SAVED_DNS_MODE)
                .remove(BoostPreferences.KEY_SESSION_SAVED_DNS_SPECIFIER)
                .remove(BoostPreferences.KEY_SESSION_STOPPED_APPS)
                .apply()
            CommandLog.add(
                CommandLog.Level.INFO,
                "SESSION",
                "Session ended; game mode reset, DND/DNS restored, frozen apps re-enabled",
                pkg,
                context = context,
            )
            Handler(Looper.getMainLooper()).post {
                listener?.onSessionChanged(pkg, false)
                then?.invoke()
            }
        }.apply { isDaemon = true }.start()
    }

    /** The frame-rate source signature so the service knows when to re-resolve a layer. */
    fun noteFrameSignature(signature: String?) {
        lastFrameSignature = signature
    }

    fun lastFrameSignature(): String? = lastFrameSignature

    private val watch = object : Runnable {
        override fun run() {
            if (!running) return
            val ctx = context
            if (ctx != null) {
                val foreground = ForegroundApp.current(ctx)
                listener?.onForegroundPackage(foreground)
                val tracked = activePackage
                if (tracked != null) {
                    if (foreground == tracked) {
                        absentTicks = 0
                    } else {
                        absentTicks++
                        // Android's own launcher, Settings or a permission dialog can sit on top
                        // for a moment; only end after several consecutive misses so a system
                        // dialog cannot tear down a session the user is still in.
                        if (absentTicks >= ABSENT_TICKS_BEFORE_END) {
                            end(ctx, listener)
                        }
                    }
                }
            }
            handler?.postDelayed(this, WATCH_INTERVAL_MS)
        }
    }

    private fun acquireWakeLock() {
        if (wakeLock != null) return
        val ctx = context ?: return
        try {
            val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "FpsMaxxing:game").apply {
                setReferenceCounted(false)
                acquire(60 * 60 * 1000L)
            }
        } catch (_: Throwable) {
            wakeLock = null
        }
    }

    private fun releaseWakeLock() {
        try {
            wakeLock?.takeIf { it.isHeld }?.release()
        } catch (_: Throwable) {
        }
        wakeLock = null
    }

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(BoostPreferences.GAME_SPACE_STORE, Context.MODE_PRIVATE)
}
