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
import android.widget.ImageView
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.google.android.material.button.MaterialButton
import rikka.shizuku.Shizuku
import kotlin.math.abs

/**
 * Opt-in Game Space monitor. Usage Access detects only the selected package;
 * the user's overlay permission shows its live FPS and dismissible controls.
 */
class GameSpaceService : Service() {
    companion object {
        private const val CHANNEL_ID = "game_space_monitor"
        private const val NOTIFICATION_ID = 3412
        private const val POLL_INTERVAL_MS = 1_000L
        private const val FPS_POLL_INTERVAL_MS = 2_000L
        const val ACTION_REAPPLY = "official.fps.changer.action.REAPPLY_GAME_MODE"
        const val ACTION_SYNC_SELECTION = "official.fps.changer.action.SYNC_SELECTED_GAME"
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
    private var fpsThread: HandlerThread? = null
    private var fpsHandler: Handler? = null
    private var windowManager: WindowManager? = null
    private var usageStatsManager: UsageStatsManager? = null
    @Volatile private var selectedPackage: String? = null
    private var observedPackage: String? = null
    private var eventCursor = System.currentTimeMillis() - 24L * 60L * 60L * 1_000L
    private var eventHistoryBootstrapped = false
    @Volatile private var activeGamePackage: String? = null
    @Volatile private var fpsPollPackage: String? = null
    private var lastAutoBoostPackage: String? = null
    private var overlayRoot: View? = null
    private var overlayParams: WindowManager.LayoutParams? = null
    private var panel: View? = null
    private var gameNameView: TextView? = null
    private var gameIconView: ImageView? = null
    private var currentFpsView: TextView? = null
    private var fpsBubbleValueView: TextView? = null
    private var fpsHintView: TextView? = null
    private var targetFpsView: TextView? = null
    private var statusView: TextView? = null
    private var boostButton: MaterialButton? = null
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

    private val fpsPollTask = object : Runnable {
        override fun run() {
            val packageName = fpsPollPackage ?: return
            if (activeGamePackage != packageName || selectedPackage != packageName) return
            val reading = readSelectedGameFps(packageName)
            mainHandler.post {
                if (activeGamePackage == packageName && selectedPackage == packageName) {
                    renderFps(reading.first, reading.second)
                }
            }
            if (activeGamePackage == packageName && selectedPackage == packageName) {
                fpsHandler?.postDelayed(this, FPS_POLL_INTERVAL_MS)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        usageStatsManager = getSystemService(USAGE_STATS_SERVICE) as? UsageStatsManager
        detectorThread = HandlerThread("game-space-monitor").also { it.start() }
        detectorHandler = Handler(detectorThread!!.looper)
        fpsThread = HandlerThread("game-space-fps-monitor").also { it.start() }
        fpsHandler = Handler(fpsThread!!.looper)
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
        selectedPackage = gameSpacePrefs.getString(BoostPreferences.KEY_SELECTED_PACKAGE, null)
            ?.takeIf { it.isNotBlank() }
        if (activeGamePackage != null && activeGamePackage != selectedPackage) {
            updateActiveGame(null)
        }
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
            val active = activeGamePackage?.takeIf { it == selectedPackage }
            if (active != null) {
                applySavedBoost(active, automatic = false)
            } else {
                detectorHandler?.post {
                    val foreground = detectForegroundPackage()
                    mainHandler.post {
                        updateActiveGame(foreground)
                        if (foreground != null &&
                            foreground == selectedPackage &&
                            !gameSpacePrefs.getBoolean(BoostPreferences.KEY_AUTO_BOOST, true)
                        ) {
                            applySavedBoost(foreground, automatic = false)
                        }
                    }
                }
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        detectorHandler?.removeCallbacksAndMessages(null)
        detectorThread?.quitSafely()
        fpsHandler?.removeCallbacksAndMessages(null)
        fpsThread?.quitSafely()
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
            .setContentText(selectedPackage?.let { "Watching ${appLabel(it)} for live FPS controls." } ?: "Select a game in Booster to enable game-only controls.")
            .setContentIntent(openApp)
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun detectForegroundPackage(): String? {
        val manager = usageStatsManager ?: return null
        val now = System.currentTimeMillis()
        val begin = if (eventHistoryBootstrapped) {
            (eventCursor - 1_500L).coerceAtLeast(now - 12_000L)
        } else {
            (now - 24L * 60L * 60L * 1_000L).coerceAtLeast(0L)
        }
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
            eventHistoryBootstrapped = true
            observedPackage?.takeIf { it == selectedPackage }
        } catch (_: SecurityException) {
            eventCursor = now
            eventHistoryBootstrapped = true
            null
        } catch (_: Throwable) {
            eventCursor = now
            eventHistoryBootstrapped = true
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
        val selectedForeground = packageName?.takeIf { it == selectedPackage }
        if (selectedForeground == activeGamePackage) return
        activeGamePackage = selectedForeground
        fpsHandler?.removeCallbacks(fpsPollTask)
        fpsPollPackage = selectedForeground
        if (selectedForeground == null) {
            lastAutoBoostPackage = null
            removeOverlay()
            return
        }

        showOverlay(selectedForeground)
        renderFps(null, "Waiting for fresh SurfaceFlinger frame data…")
        fpsHandler?.post(fpsPollTask)
        if (lastAutoBoostPackage != selectedForeground) {
            lastAutoBoostPackage = selectedForeground
            if (gameSpacePrefs.getBoolean(BoostPreferences.KEY_AUTO_BOOST, true)) {
                applySavedBoost(selectedForeground, automatic = true)
            } else {
                setOverlayStatus("Selected game detected • tap to apply its saved request.")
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
            gameIconView = view.findViewById(R.id.gameSpaceGameIcon)
            currentFpsView = view.findViewById(R.id.gameSpaceCurrentFps)
            fpsBubbleValueView = view.findViewById(R.id.gameSpaceFpsBubbleValue)
            fpsHintView = view.findViewById(R.id.gameSpaceFpsHint)
            targetFpsView = view.findViewById(R.id.gameSpaceTargetFps)
            statusView = view.findViewById(R.id.gameSpaceStatus)
            boostButton = view.findViewById(R.id.btnOverlayBoost)
            bindOverlayControls(view)
            view
        }

        gameNameView?.text = appLabel(packageName)
        gameIconView?.setImageDrawable(appIcon(packageName))
        val fps = perGamePrefs.getInt(BoostPreferences.fpsKey(packageName), 60).coerceIn(30, 240)
        boostButton?.text = "Apply $fps FPS request"
        targetFpsView?.text = "$fps FPS"
        if (panel?.visibility != View.VISIBLE) {
            setOverlayStatus("Selected game detected • target request: $fps FPS.")
        }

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
            } catch (_: RuntimeException) {
                removeOverlay()
            }
        }
    }

    private fun bindOverlayControls(root: View) {
        root.findViewById<MaterialButton>(R.id.btnOverlayBoost).setOnClickListener {
            activeGamePackage?.takeIf { it == selectedPackage }
                ?.let { applySavedBoost(it, automatic = false) }
        }
        root.findViewById<MaterialButton>(R.id.btnOverlayCollapse).setOnClickListener {
            setPanelExpanded(false)
        }
        root.findViewById<View>(R.id.btnGameSpaceBubble).setOnTouchListener { _, event ->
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
                            val root = overlayRoot
                            val displayWidth = resources.displayMetrics.widthPixels
                            val displayHeight = resources.displayMetrics.heightPixels
                            val viewWidth = root?.width?.takeIf { it > 0 } ?: dp(76)
                            val viewHeight = root?.height?.takeIf { it > 0 } ?: dp(68)
                            params.x = (dragOriginX - dx.toInt())
                                .coerceIn(0, (displayWidth - viewWidth).coerceAtLeast(0))
                            val maxCenterOffset = ((displayHeight - viewHeight) / 2).coerceAtLeast(0)
                            params.y = (dragOriginY + dy.toInt()).coerceIn(-maxCenterOffset, maxCenterOffset)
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
        val root = overlayRoot
        try {
            if (root != null && root.parent != null) windowManager?.removeView(root)
        } catch (_: Throwable) {
        }
        overlayRoot = null
        overlayParams = null
        panel = null
        gameNameView = null
        gameIconView = null
        currentFpsView = null
        fpsBubbleValueView = null
        fpsHintView = null
        targetFpsView = null
        statusView = null
        boostButton = null
        isExpanded = false
    }

    private fun applySavedBoost(packageName: String, automatic: Boolean) {
        if (packageName.isBlank() ||
            packageName != selectedPackage ||
            packageName != gameSpacePrefs.getString(BoostPreferences.KEY_SELECTED_PACKAGE, null)
        ) return

        val fps = perGamePrefs.getInt(BoostPreferences.fpsKey(packageName), 60).coerceIn(30, 240)
        val scale = perGamePrefs.getString(BoostPreferences.scaleKey(packageName), "disable") ?: "disable"
        val priority = gameSpacePrefs.getBoolean(BoostPreferences.KEY_PERFORMANCE_PRIORITY, true)
        targetFpsView?.text = "$fps FPS"
        boostButton?.text = "Apply $fps FPS request"
        setOverlayStatus(if (automatic) "Applying saved $fps FPS request…" else "Applying $fps FPS request…")

        Thread {
            val result = try {
                when {
                    gameSpacePrefs.getString(BoostPreferences.KEY_SELECTED_PACKAGE, null) != packageName ->
                        ShResult(false, "Request cancelled because the selected game changed.")
                    !Shizuku.pingBinder() ->
                        ShResult(false, "Shizuku is not running. Start it, then open the booster to retry.")
                    Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED ->
                        ShResult(false, "Grant Shizuku permission in Game FPS Booster, then retry.")
                    else -> GameModeController.apply(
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
                if (activeGamePackage != packageName || selectedPackage != packageName) return@post
                val message = if (result.ok) {
                    "ADB shell request accepted for this game • $fps FPS target. Actual FPS is shown above when available."
                } else {
                    result.out.lineSequence().firstOrNull().orEmpty().take(150)
                }
                statusView?.text = message
            }
        }.start()
    }

    private fun readSelectedGameFps(packageName: String): Pair<Int?, String> = try {
        when {
            !Shizuku.pingBinder() -> null to "FPS unavailable • start Shizuku to read frame data."
            Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED ->
                null to "FPS unavailable • grant Shizuku permission in Game FPS Booster."
            else -> {
                val fps = SurfaceFlingerFpsMonitor.readFps(packageName, Mode.SHIZUKU)
                if (fps == null) {
                    null to "No fresh SurfaceFlinger frame data exposed for this game."
                } else {
                    fps to "Live estimate • read-only ADB shell / SurfaceFlinger"
                }
            }
        }
    } catch (_: Throwable) {
        null to "FPS telemetry is unavailable on this device."
    }

    private fun renderFps(fps: Int?, hint: String) {
        val value = fps?.toString() ?: "—"
        currentFpsView?.text = value
        fpsBubbleValueView?.text = value
        fpsHintView?.text = hint
        overlayRoot?.findViewById<View>(R.id.btnGameSpaceBubble)?.contentDescription =
            if (fps == null) "Live FPS unavailable. Open Game Space controls."
            else "Live FPS $fps. Open Game Space controls."
    }

    private fun setOverlayStatus(message: String) {
        mainHandler.post { statusView?.text = message }
    }

    private fun appLabel(packageName: String): String = try {
        packageManager.getApplicationInfo(packageName, 0).loadLabel(packageManager).toString()
    } catch (_: Throwable) {
        packageName
    }

    private fun appIcon(packageName: String) = try {
        packageManager.getApplicationInfo(packageName, 0).loadIcon(packageManager)
    } catch (_: Throwable) {
        getDrawable(android.R.drawable.sym_def_app_icon)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
