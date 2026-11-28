package official.fps.changer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.google.android.material.button.MaterialButton
import rikka.shizuku.Shizuku
import kotlin.math.abs

/**
 * Opt-in Game Space monitor. Usage Access detects a foreground game, and the
 * user's overlay permission is used only to show a small, dismissible control.
 */
class GameSpaceService : Service() {
    companion object {
        private const val CHANNEL_ID = "game_space_monitor"
        private const val NOTIFICATION_ID = 3412
        private const val POLL_INTERVAL_MS = 1_000L
        const val ACTION_REAPPLY = "official.fps.changer.action.REAPPLY_GAME_MODE"
        private const val ACTION_STOP = "official.fps.changer.action.STOP_GAME_SPACE"
    }

    private val gameSpacePrefs by lazy {
        getSharedPreferences(BoostPreferences.GAME_SPACE_STORE, Context.MODE_PRIVATE)
    }
    private val perGamePrefs by lazy {
        getSharedPreferences(BoostPreferences.PER_GAME_STORE, Context.MODE_PRIVATE)
    }
    private val mainHandler = Handler(android.os.Looper.getMainLooper())
    private var detectorThread: HandlerThread? = null
    private var detectorHandler: Handler? = null
    private var windowManager: WindowManager? = null
    private var usageStatsManager: UsageStatsManager? = null
    private var trackedPackages: Set<String> = emptySet()
    private var observedPackage: String? = null
    private var eventCursor = System.currentTimeMillis() - 5_000L
    private var activeGamePackage: String? = null
    private var lastAutoBoostPackage: String? = null
    private var overlayRoot: View? = null
    private var overlayParams: WindowManager.LayoutParams? = null
    private var panel: View? = null
    private var gameNameView: TextView? = null
    private var statusView: TextView? = null
    private var boostButton: MaterialButton? = null
    private var bubbleButton: MaterialButton? = null
    private var isExpanded = false
    private var dragStartX = 0f
    private var dragStartY = 0f
    private var dragOriginX = 0
    private var dragOriginY = 0
    private var didDrag = false

    private val pollTask = object : Runnable {
        override fun run() {
            val foreground = detectForegroundPackage()
            mainHandler.post { updateActiveGame(foreground) }
            detectorHandler?.postDelayed(this, POLL_INTERVAL_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        usageStatsManager = getSystemService(USAGE_STATS_SERVICE) as? UsageStatsManager
        detectorThread = HandlerThread("game-space-monitor").also { it.start() }
        detectorHandler = Handler(detectorThread!!.looper)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        trackedPackages = gameSpacePrefs.getStringSet(
            BoostPreferences.KEY_GAME_PACKAGES,
            emptySet()
        )?.toSet().orEmpty()
        createNotificationChannel()
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        detectorHandler?.removeCallbacks(pollTask)
        detectorHandler?.post(pollTask)
        if (intent?.action == ACTION_REAPPLY) {
            activeGamePackage?.let { applySavedBoost(it, automatic = false) }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        detectorHandler?.removeCallbacksAndMessages(null)
        detectorThread?.quitSafely()
        removeOverlay()
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE) else stopForeground(true)
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "Game Space",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows when Game Space is monitoring a foreground game."
                setShowBadge(false)
            }
        )
    }

    private fun buildNotification(): Notification {
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_game_space_24)
            .setContentTitle("Game Space is on")
            .setContentText("Watching for your installed games to show the floating controls.")
            .setContentIntent(openApp)
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun detectForegroundPackage(): String? {
        val manager = usageStatsManager ?: return null
        val now = System.currentTimeMillis()
        val begin = (eventCursor - 1_500L).coerceAtLeast(now - 12_000L)
        return try {
            val events = manager.queryEvents(begin, now)
            val event = UsageEvents.Event()
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                val pkg = event.packageName ?: continue
                when {
                    isForegroundEvent(event.eventType) -> observedPackage = pkg
                    isBackgroundEvent(event.eventType) && observedPackage == pkg -> observedPackage = null
                }
            }
            eventCursor = now
            observedPackage?.takeIf { it in trackedPackages }
        } catch (_: SecurityException) {
            eventCursor = now
            null
        } catch (_: Throwable) {
            eventCursor = now
            null
        }
    }

    private fun isForegroundEvent(type: Int): Boolean =
        type == UsageEvents.Event.MOVE_TO_FOREGROUND ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && type == UsageEvents.Event.ACTIVITY_RESUMED)

    private fun isBackgroundEvent(type: Int): Boolean =
        type == UsageEvents.Event.MOVE_TO_BACKGROUND ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                (type == UsageEvents.Event.ACTIVITY_PAUSED || type == UsageEvents.Event.ACTIVITY_STOPPED))

    private fun updateActiveGame(packageName: String?) {
        if (packageName == activeGamePackage) return
        activeGamePackage = packageName
        if (packageName == null) {
            lastAutoBoostPackage = null
            removeOverlay()
            return
        }

        showOverlay(packageName)
        if (lastAutoBoostPackage != packageName) {
            lastAutoBoostPackage = packageName
            if (gameSpacePrefs.getBoolean(BoostPreferences.KEY_AUTO_BOOST, true)) {
                applySavedBoost(packageName, automatic = true)
            } else {
                setOverlayStatus("Game detected • tap below to apply your saved request.")
            }
        }
    }

    private fun showOverlay(packageName: String) {
        if (!Settings.canDrawOverlays(this)) return
        val root = overlayRoot ?: run {
            val view = LayoutInflater.from(this).inflate(R.layout.view_game_space_overlay, null, false)
            overlayRoot = view
            panel = view.findViewById(R.id.gameSpacePanel)
            gameNameView = view.findViewById(R.id.gameSpaceGameName)
            statusView = view.findViewById(R.id.gameSpaceStatus)
            boostButton = view.findViewById(R.id.btnOverlayBoost)
            bubbleButton = view.findViewById(R.id.btnGameSpaceBubble)
            bindOverlayControls(view)
            view
        }

        gameNameView?.text = appLabel(packageName)
        val fps = perGamePrefs.getInt(BoostPreferences.fpsKey(packageName), 60)
        boostButton?.text = "Request $fps FPS"
        if (panel?.visibility != View.VISIBLE) setOverlayStatus("Game detected • target request: $fps FPS.")

        if (root.parent == null) {
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                x = dp(12)
                y = 0
            }
            overlayParams = params
            try {
                windowManager?.addView(root, params)
            } catch (_: SecurityException) {
                overlayRoot = null
                overlayParams = null
            } catch (_: WindowManager.BadTokenException) {
                overlayRoot = null
                overlayParams = null
            }
        }
    }

    private fun bindOverlayControls(root: View) {
        root.findViewById<MaterialButton>(R.id.btnOverlayBoost).setOnClickListener {
            activeGamePackage?.let { applySavedBoost(it, automatic = false) }
        }
        root.findViewById<MaterialButton>(R.id.btnOverlayCollapse).setOnClickListener {
            setPanelExpanded(false)
        }
        root.findViewById<MaterialButton>(R.id.btnGameSpaceBubble).setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val params = overlayParams
                    if (params != null) {
                        dragStartX = event.rawX
                        dragStartY = event.rawY
                        dragOriginX = params.x
                        dragOriginY = params.y
                        didDrag = false
                    }
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val params = overlayParams
                    if (params != null) {
                        val dx = event.rawX - dragStartX
                        val dy = event.rawY - dragStartY
                        if (abs(dx) > dp(5) || abs(dy) > dp(5)) didDrag = true
                        if (didDrag) {
                            params.x = (dragOriginX - dx.toInt()).coerceAtLeast(0)
                            params.y = dragOriginY + dy.toInt()
                            val root = overlayRoot
                            try {
                                if (root != null) windowManager?.updateViewLayout(root, params)
                            } catch (_: Throwable) {
                            }
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!didDrag) setPanelExpanded(!isExpanded)
                    true
                }
                MotionEvent.ACTION_CANCEL -> true
                else -> true
            }
        }
    }

    private fun setPanelExpanded(expanded: Boolean) {
        isExpanded = expanded
        panel?.visibility = if (expanded) View.VISIBLE else View.GONE
        overlayRoot?.animate()?.cancel()
        overlayRoot?.alpha = if (expanded) 0.92f else 1f
        overlayRoot?.animate()?.alpha(1f)?.setDuration(160L)?.start()
        val root = overlayRoot
        val params = overlayParams
        if (root != null && params != null && root.parent != null) {
            try {
                windowManager?.updateViewLayout(root, params)
            } catch (_: Throwable) {
            }
        }
    }

    private fun removeOverlay() {
        val root = overlayRoot ?: return
        try {
            if (root.parent != null) windowManager?.removeView(root)
        } catch (_: Throwable) {
        }
        overlayRoot = null
        overlayParams = null
        panel = null
        gameNameView = null
        statusView = null
        boostButton = null
        bubbleButton = null
        isExpanded = false
    }

    private fun applySavedBoost(packageName: String, automatic: Boolean) {
        val fps = perGamePrefs.getInt(BoostPreferences.fpsKey(packageName), 60).coerceIn(30, 240)
        val scale = perGamePrefs.getString(BoostPreferences.scaleKey(packageName), "disable") ?: "disable"
        val priority = gameSpacePrefs.getBoolean(BoostPreferences.KEY_PERFORMANCE_PRIORITY, true)
        setOverlayStatus(if (automatic) "Applying saved $fps FPS request…" else "Applying $fps FPS request…")

        Thread {
            val result = try {
                if (!Shizuku.pingBinder()) {
                    ShResult(false, "Shizuku is not running. Start it, then open the booster to retry.")
                } else if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                    ShResult(false, "Grant Shizuku permission in Game FPS Booster, then retry.")
                } else {
                    GameModeController.apply(
                        packageName,
                        Mode.SHIZUKU,
                        fps,
                        scale,
                        priority
                    ) ?: ShResult(false, "Android Game Mode requests need Android 12 or newer.")
                }
            } catch (error: Throwable) {
                ShResult(false, "Game Space request failed: ${error.message ?: error.javaClass.simpleName}")
            }
            mainHandler.post {
                val message = if (result.ok) {
                    "Request sent • $fps FPS target. Device/game limits still apply."
                } else {
                    result.out.lineSequence().firstOrNull().orEmpty().take(150)
                }
                setOverlayStatus(message)
            }
        }.start()
    }

    private fun setOverlayStatus(message: String) {
        mainHandler.post { statusView?.text = message }
    }

    private fun appLabel(packageName: String): String = try {
        packageManager.getApplicationInfo(packageName, 0).loadLabel(packageManager).toString()
    } catch (_: Throwable) {
        packageName
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
