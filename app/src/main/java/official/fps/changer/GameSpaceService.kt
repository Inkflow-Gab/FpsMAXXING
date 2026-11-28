package official.fps.changer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Game Space: the floating HUD plus the live boost session.
 *
 * What it does while [BoostPreferences.KEY_ENABLED] is on:
 *  - Shows a draggable bubble whose headline number is the selected game's frame rate as
 *    measured by SurfaceFlinger. Tapping it opens the full telemetry panel.
 *  - Polls read-only telemetry (CPU, RAM, battery temperature, thermal status, network) for
 *    that panel, on a background thread, and stops polling when the screen is off.
 *  - Applies the selected game's [BoostPlan] when the game comes to the front, and restores
 *    the system changes when the session ends.
 *
 * What it refuses to do: run a boost for any package other than the selected one, keep a
 * system-wide tweak alive after the session ends, or touch the game when it is not running.
 */
class GameSpaceService : Service(), SessionSupervisor.Listener {

    companion object {
        private const val TAG = "GameSpaceService"

        const val ACTION_REAPPLY = "official.fps.changer.action.REAPPLY_GAME_MODE"
        const val ACTION_RESTORE = "official.fps.changer.action.RESTORE_GAME_MODE"
        const val ACTION_SYNC_SELECTION = "official.fps.changer.action.SYNC_SELECTED_GAME"
        const val ACTION_STOP = "official.fps.changer.action.STOP_GAME_SPACE"
        const val ACTION_HIDE_OVERLAY = "official.fps.changer.action.HIDE_OVERLAY"
        const val ACTION_ENABLE_OVERLAY = "official.fps.changer.action.ENABLE_OVERLAY"

        private const val CHANNEL_ID = "game_space_monitor"
        private const val NOTIFICATION_ID = 3412
        private const val FPS_INTERVAL_MS = 1_000L
        private const val TELEMETRY_INTERVAL_MS = 2_000L
        private const val AUTO_BOOST_RETRY_MS = 60_000L
        private const val REQUEST_OPEN = 10
        private const val REQUEST_STOP = 11
        private const val REQUEST_RESTORE = 12
        private const val REQUEST_TOGGLE_HUD = 13
        private const val REQUEST_PASSTHROUGH = 14
        const val ACTION_TOGGLE_PASSTHROUGH = "official.fps.changer.TOGGLE_PASSTHROUGH"
    }

    private val prefs by lazy {
        getSharedPreferences(BoostPreferences.GAME_SPACE_STORE, Context.MODE_PRIVATE)
    }
    private val perGamePrefs by lazy {
        getSharedPreferences(BoostPreferences.PER_GAME_STORE, Context.MODE_PRIVATE)
    }
    private val mainHandler = Handler(Looper.getMainLooper())
    private var workerThread: HandlerThread? = null
    private var worker: Handler? = null
    private var fpsThread: HandlerThread? = null
    private var fpsHandler: Handler? = null

    private var windowManager: WindowManager? = null
    private var bubbleView: View? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var panelView: View? = null
    private var panelParams: WindowManager.LayoutParams? = null
    private var panelExpanded = false
    private var hudVisible = true

    private var bubbleValue: TextView? = null
    private var bubbleUnit: TextView? = null
    private var bubbleBar: View? = null
    private var bubbleDot: View? = null
    private var panelGameName: TextView? = null
    private var panelGameIcon: ImageView? = null
    private var panelStatePill: TextView? = null
    private var panelFps: TextView? = null
    private var panelFpsSource: TextView? = null
    private var panelTargetFps: TextView? = null
    private var panelHz: TextView? = null
    private var panelCpu: TextView? = null
    private var panelRam: TextView? = null
    private var panelTemp: TextView? = null
    private var panelFrameTime: TextView? = null
    private var panelThermal: TextView? = null
    private var panelNet: TextView? = null
    private var panelStatus: TextView? = null
    private var panelBoostButton: MaterialButton? = null
    private var sizeSlider: com.google.android.material.slider.Slider? = null
    private var sizeValueLabel: TextView? = null

    private var dragStartX = 0f
    private var dragStartY = 0f
    private var dragOriginX = 0
    private var dragOriginY = 0
    private var dragMoved = false
    private var touchSlop = 12

    /**
     * Bubble scale, 0.6–1.8, persisted so the size survives a reboot.
     *
     * The bubble is a plain overlay window, so "resize" means recomputing the window size and
     * every text size inside it from [OverlayGeometry] — there is no layout weight to lean on.
     */
    @Volatile
    private var overlayScale = BoostPreferences.OVERLAY_SCALE_DEFAULT

    /**
     * True while the bubble ignores touch entirely.
     *
     * `TYPE_APPLICATION_OVERLAY` windows still receive their own input region, so a bubble
     * sitting in the corner of a game swallows the first tap near it. When pass-through is on
     * the window is `FLAG_NOT_TOUCHABLE`, which hands every event to the game underneath and
     * leaves the notification (and the in-app toggle) as the way back. That is the only way to
     * guarantee a tap in the game is never delayed by this app.
     */
    @Volatile
    private var passThrough = false

    @Volatile
    private var selectedPackage: String? = null
    @Volatile
    private var lastFps: Int? = null
    @Volatile
    private var lastFpsSource: SurfaceFlingerFpsMonitor.Source? = null
    private var panelHzValue = 60
    private var boostInFlight = false
    @Volatile
    private var lastForeground: String? = null

    /**
     * The last package an automatic boost was attempted for, and when.
     *
     * The session supervisor ticks every second and a half. If Android refuses a Game Mode
     * request the session never becomes active, so without this the same failing boost would
     * be retried forever — a shell command every couple of seconds for as long as the game is
     * open. Auto-boost runs at most once per launch ([AUTO_BOOST_RETRY_MS] apart).
     */
    private var autoBoostPackage: String? = null
    private var autoBoostAt = 0L

    private val fpsTick = object : Runnable {
        override fun run() {
            pollFps()
            fpsHandler?.postDelayed(this, FPS_INTERVAL_MS)
        }
    }

    private val telemetryTick = object : Runnable {
        override fun run() {
            pollTelemetry()
            worker?.postDelayed(this, TELEMETRY_INTERVAL_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        CommandLog.install(this)
        overlayScale = OverlayGeometry.clampScale(
            prefs.getFloat(BoostPreferences.KEY_OVERLAY_SCALE, BoostPreferences.OVERLAY_SCALE_DEFAULT)
        )
        passThrough = prefs.getBoolean(BoostPreferences.KEY_OVERLAY_PASSTHROUGH, false)
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        touchSlop = (12 * resources.displayMetrics.density).roundToInt()
        workerThread = HandlerThread("game-space-telemetry").also { it.start() }
        worker = Handler(workerThread!!.looper)
        fpsThread = HandlerThread("game-space-fps").also { it.start() }
        fpsHandler = Handler(fpsThread!!.looper)
        panelHzValue = DeviceMetrics.panelHz(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        CommandLog.install(this)
        createNotificationChannel()
        if (intent?.action != ACTION_STOP) {
            // every path that reaches here was started with startForegroundService
            startForegroundCompat(buildNotification(SessionSupervisor.isActive()))
        }

        when (intent?.action) {
            ACTION_STOP -> {
                gameFinished()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_RESTORE -> {
                SessionSupervisor.end(this, this)
                updateNotification(active = false)
                setStatus("Restored. Game mode, DND and DNS returned to their saved values.")
                return START_STICKY
            }
            ACTION_HIDE_OVERLAY -> {
                hudVisible = false
                prefs.edit().putBoolean(BoostPreferences.KEY_OVERLAY_VISIBLE, false).apply()
                hideOverlayWindows()
                updateNotification(SessionSupervisor.isActive())
                return START_STICKY
            }
            ACTION_TOGGLE_PASSTHROUGH -> {
                if (hudVisible) {
                    togglePassThrough()
                    updateNotification(SessionSupervisor.isActive())
                } else {
                    setStatus("Turn the HUD on before changing how the bubble takes taps.")
                }
                return START_STICKY
            }
            ACTION_ENABLE_OVERLAY -> {
                hudVisible = true
                prefs.edit().putBoolean(BoostPreferences.KEY_OVERLAY_VISIBLE, true).apply()
                ensureOverlay()
                scheduleFpsTicks()
                updateNotification(SessionSupervisor.isActive())
                return START_STICKY
            }
        }

        selectedPackage = prefs.getString(BoostPreferences.KEY_SELECTED_PACKAGE, null)
            ?.takeIf { BoostController.isValidPackageName(it) }
        panelHzValue = DeviceMetrics.panelHz(this)

        if (!Settings.canDrawOverlays(this)) {
            prefs.edit().putBoolean(BoostPreferences.KEY_ENABLED, false).apply()
            stopSelf()
            return START_NOT_STICKY
        }

        hudVisible = prefs.getBoolean(BoostPreferences.KEY_OVERLAY_VISIBLE, true)
        SessionSupervisor.start(this, this)
        if (hudVisible) ensureOverlay()

        val knownForeground = ForegroundApp.current(this)
        onForegroundPackage(knownForeground)

        scheduleFpsTicks()
        worker?.removeCallbacks(telemetryTick)
        worker?.post(telemetryTick)

        when (intent?.action) {
            ACTION_REAPPLY -> {
                val active = SessionSupervisor.activePackage
                if (active != null && active == selectedPackage) {
                    runBoost(active, automatic = false)
                } else {
                    val pkg = selectedPackage
                    if (pkg != null && knownForeground == pkg) {
                        runBoost(pkg, automatic = false)
                    } else {
                        setStatus("Open ${appLabel(pkg ?: "")} first — boosts run only for the selected game.")
                    }
                }
            }
            ACTION_SYNC_SELECTION -> {
                if (SessionSupervisor.activePackage != selectedPackage) {
                    SessionSupervisor.end(this, this)
                    setStatus("Selection changed to ${appLabel(selectedPackage.orEmpty())}.")
                }
                // The app's Home screen writes size and tap-through straight to preferences;
                // re-reading them here is what makes a change from the app visible on the
                // floating bubble without restarting the service.
                val newScale = OverlayGeometry.clampScale(
                    prefs.getFloat(BoostPreferences.KEY_OVERLAY_SCALE, BoostPreferences.OVERLAY_SCALE_DEFAULT)
                )
                val newPassThrough = prefs.getBoolean(BoostPreferences.KEY_OVERLAY_PASSTHROUGH, false)
                if (newPassThrough != passThrough) {
                    passThrough = newPassThrough
                    rebuildBubble()
                } else if (newScale != overlayScale) {
                    applyScale(newScale, persist = false)
                    sizeSlider?.value = newScale
                }
                applyBubbleAlpha()
                refreshGameHeader()
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        fpsHandler?.removeCallbacksAndMessages(null)
        fpsThread?.quitSafely()
        worker?.removeCallbacksAndMessages(null)
        workerThread?.quitSafely()
        val wasActive = SessionSupervisor.isActive()
        SessionSupervisor.stop()
        hideOverlayWindows()
        if (wasActive) {
            // Turning the HUD off ends the gaming session, so Do Not Disturb, Private DNS and
            // any frozen app are put back instead of being left behind.
            SessionSupervisor.end(this, null)
        }
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE) else stopForeground(true)
        super.onDestroy()
    }

    // ── Session callbacks ────────────────────────────────────────────────────────

    override fun onForegroundPackage(packageName: String?) {
        lastForeground = packageName
        val selected = selectedPackage ?: return
        refreshGameHeader()
        if (packageName == selected) {
            if (!SessionSupervisor.isActive() || SessionSupervisor.activePackage != selected) {
                // Fresh launch of the selected game: apply the saved plan once.
                val now = System.currentTimeMillis()
                val cooling = autoBoostPackage == selected && now - autoBoostAt < AUTO_BOOST_RETRY_MS
                if (prefs.getBoolean(BoostPreferences.KEY_AUTO_BOOST, true) && !cooling && !boostInFlight) {
                    autoBoostPackage = selected
                    autoBoostAt = now
                    runBoost(selected, automatic = true)
                } else if (!prefs.getBoolean(BoostPreferences.KEY_AUTO_BOOST, true)) {
                    setStatus("Game detected. Tap Boost to apply the saved plan.")
                    restartFpsPoller()
                }
            }
        } else if (packageName != null && packageName != this.packageName && packageName != "official.fps.changer") {
            // The selected game is not what the user is looking at; there is nothing to
            // measure, so the bubble says so rather than showing the other app's cadence.
            lastFps = null
            lastFpsSource = null
            autoBoostPackage = null
            autoBoostAt = 0L
            renderFps()
        }
    }

    override fun onSessionChanged(packageName: String?, active: Boolean) {
        mainHandler.post {
            if (packageName != null && packageName != selectedPackage) return@post
            panelStatePill?.text = if (active) "LIVE" else "IDLE"
            if (active) {
                setStatus("Boost active for ${appLabel(packageName.orEmpty())}.")
            } else {
                // The reading stays live: the game is still in front, so the HUD keeps
                // measuring it even though the boost session is over.
                setStatus("Session ended. Saved system values were restored.")
                restartFpsPoller()
            }
            updateNotification(active)
            refreshGameHeader()
        }
    }

    // ── Boost ────────────────────────────────────────────────────────────────────

    private fun runBoost(packageName: String, automatic: Boolean) {
        if (boostInFlight) return
        val selected = prefs.getString(BoostPreferences.KEY_SELECTED_PACKAGE, null)
        if (packageName != selectedPackage || packageName != selected) {
            setStatus("Ignored: ${appLabel(packageName)} is not the selected game.")
            return
        }
        val plan = BoostPlanStore.load(perGamePrefs, packageName)
        boostInFlight = true
        panelBoostButton?.isEnabled = false
        panelBoostButton?.text = "Boosting…"
        setStatus(if (automatic) "Auto-applying ${plan.fps} FPS for this game…" else "Applying ${plan.fps} FPS…")

        Thread {
            var report: BoostController.Report? = null
            BoostController.apply(this, packageName, plan, done = { report = it })
            val finished = report
            mainHandler.post {
                boostInFlight = false
                panelBoostButton?.isEnabled = true
                panelBoostButton?.text = "Boost"
                if (packageName != selectedPackage) return@post
                if (finished == null) return@post
                val summary = finished.steps
                    .filter { it.ok != null }
                    .joinToString(" · ") { step -> (if (step.ok == true) "✓ " else "× ") + step.label }
                setStatus(
                    if (finished.anySuccess) "Applied for ${appLabel(packageName)}\n$summary"
                    else "Nothing was accepted by Android\n$summary"
                )
                if (finished.anySuccess) {
                    SessionSupervisor.begin(this, packageName, plan.keepCpuAwake, this)
                }
                restartFpsPoller()
                updateNotification(SessionSupervisor.isActive())
            }
        }.apply { isDaemon = true }.start()
    }

    private fun gameFinished() {
        SessionSupervisor.end(this, this)
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE) else stopForeground(true)
    }

    // ── Overlay ──────────────────────────────────────────────────────────────────

    private fun ensureOverlay() {
        if (!Settings.canDrawOverlays(this)) return
        showBubble()
        if (panelExpanded) showPanel()
        refreshGameHeader()
        renderFps()
    }

    private fun showBubble() {
        if (bubbleView != null) return
        val view = overlayInflater().inflate(R.layout.overlay_hud_bubble, null, false)
        bubbleValue = view.findViewById(R.id.hudBubbleValue)
        bubbleUnit = view.findViewById(R.id.hudBubbleUnit)
        bubbleBar = view.findViewById(R.id.hudBubbleBar)
        bubbleDot = view.findViewById(R.id.hudLiveDot)

        val size = bubbleEdgePx()
        val params = WindowManager.LayoutParams(
            bubbleWindowPx(),
            bubbleWindowPx(),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            bubbleFlags(),
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = clampX(prefs.getInt(BoostPreferences.KEY_OVERLAY_X, defaultBubbleX()))
            y = clampY(prefs.getInt(BoostPreferences.KEY_OVERLAY_Y, defaultBubbleY()))
        }
        applyScaleTo(view, size)
        try {
            windowManager?.addView(view, params)
        } catch (error: Throwable) {
            setStatus("Could not add the floating HUD: ${error.message ?: "permission revoked"}.")
            return
        }
        bubbleParams = params
        bubbleView = view
        bindBubbleTouch(view)
        applyBubbleAlpha()
        renderFps()
    }


    /**
     * Window flags for the bubble.
     *
     * The difference between `FLAG_NOT_TOUCHABLE` and the normal set is the whole point of
     * pass-through mode: a not-touchable window is left out of input dispatch, so Android
     * delivers the tap to the game in the same frame instead of first asking this window.
     */
    private fun bubbleFlags(): Int {
        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        if (passThrough) flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        return flags
    }

    private fun bubbleEdgePx(): Int =
        OverlayGeometry.bubbleSizePx(overlayScale, resources.displayMetrics.density)

    /** Gutter inside the window so the card's elevation shadow is not clipped. */
    private fun bubblePadPx(): Int = dp(8)

    /** The window itself is the card plus that gutter on both sides. */
    private fun bubbleWindowPx(): Int = bubbleEdgePx() + bubblePadPx() * 2

    /**
     * Sizes the bubble contents for the current scale.
     *
     * The card is a fixed square from the window params, so the text, the progress bar and the
     * live dot all have to be re-derived; [OverlayGeometry.bubbleType] keeps the number inside
     * the circle at every step between 60% and 180%.
     */
    private fun applyScaleTo(view: View, edgePx: Int) {
        val density = resources.displayMetrics.density
        val type = OverlayGeometry.bubbleType(edgePx, density)
        val pad = bubblePadPx()
        view.setPadding(pad, pad, pad, pad)
        val card = view.findViewById<View>(R.id.hudBubble)
        card?.layoutParams = card?.layoutParams?.apply {
            width = edgePx
            height = edgePx
        }
        (card as? MaterialCardView)?.radius = edgePx * 0.33f
        bubbleValue?.textSize = type.valueSp
        bubbleUnit?.textSize = type.unitSp
        bubbleBar?.let { bar ->
            val track = bar.parent as? View
            track?.layoutParams = track?.layoutParams?.apply {
                width = type.barWidthPx
                height = (density * 3f).roundToInt().coerceAtLeast(2)
            }
            bar.layoutParams = bar.layoutParams?.apply { width = 0 }
        }
        bubbleDot?.layoutParams = bubbleDot?.layoutParams?.apply {
            width = type.dotPx
            height = type.dotPx
        }
        view.requestLayout()
    }

    private fun applyBubbleAlpha() {
        val alpha = prefs.getFloat(BoostPreferences.KEY_OVERLAY_ALPHA, BoostPreferences.OVERLAY_ALPHA_DEFAULT)
            .coerceIn(0.3f, 1f)
        bubbleView?.alpha = alpha
    }

    /** Rebuilds the bubble window after a size or pass-through change, keeping its position. */
    private fun rebuildBubble() {
        hideBubble()
        if (hudVisible) showBubble()
    }

    private fun applyScale(scale: Float, persist: Boolean) {
        overlayScale = OverlayGeometry.clampScale(scale)
        if (persist) {
            prefs.edit().putFloat(BoostPreferences.KEY_OVERLAY_SCALE, overlayScale).apply()
        }
        if (bubbleView == null) return
        val params = bubbleParams ?: return
        val windowSize = bubbleWindowPx()
        params.width = windowSize
        params.height = windowSize
        params.x = clampX(params.x)
        params.y = clampY(params.y)
        bubbleView?.let { applyScaleTo(it, bubbleEdgePx()) }
        safeUpdate(bubbleView, params)
        sizeValueLabel?.text = "${(overlayScale * 100).roundToInt()}%"
        if (persist) renderFps()
    }

    /** Exposed for the notification's "tap-through" action. */
    @Suppress("unused")
    private fun setPassThrough(enabled: Boolean) {
        if (passThrough == enabled) return
        togglePassThrough()
    }

    private fun togglePassThrough() {
        passThrough = !passThrough
        prefs.edit().putBoolean(BoostPreferences.KEY_OVERLAY_PASSTHROUGH, passThrough).apply()
        rebuildBubble()
        setStatus(
            if (passThrough) "Bubble is pass-through: taps reach the game. Use the notification to change it."
            else "Bubble accepts taps again. Drag it, or tap for controls."
        )
    }

    private fun bindBubbleTouch(view: View) {
        var downAt = 0L
        view.findViewById<View>(R.id.hudBubble).setOnTouchListener { _, event ->
            val params = bubbleParams ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragStartX = event.rawX
                    dragStartY = event.rawY
                    dragOriginX = params.x
                    dragOriginY = params.y
                    dragMoved = false
                    downAt = System.currentTimeMillis()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - dragStartX).roundToInt()
                    val dy = (event.rawY - dragStartY).roundToInt()
                    if (abs(dx) > touchSlop || abs(dy) > touchSlop) dragMoved = true
                    if (dragMoved) {
                        params.x = clampX(dragOriginX + dx)
                        params.y = clampY(dragOriginY + dy)
                        safeUpdate(bubbleView, params)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val tapped = !dragMoved && System.currentTimeMillis() - downAt < 400
                    if (dragMoved) {
                        prefs.edit()
                            .putInt(BoostPreferences.KEY_OVERLAY_X, params.x)
                            .putInt(BoostPreferences.KEY_OVERLAY_Y, params.y)
                            .apply()
                    } else if (tapped) {
                        togglePanel()
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> true
                else -> false
            }
        }
    }

    private fun togglePanel() {
        panelExpanded = !panelExpanded
        prefs.edit().putBoolean(BoostPreferences.KEY_OVERLAY_EXPANDED, panelExpanded).apply()
        if (panelExpanded) showPanel() else hidePanel()
    }

    private fun showPanel() {
        if (panelView != null) return
        val view = overlayInflater().inflate(R.layout.overlay_hud_panel, null, false)
        panelGameName = view.findViewById(R.id.hudGameName)
        panelGameIcon = view.findViewById(R.id.hudGameIcon)
        panelStatePill = view.findViewById(R.id.hudStatePill)
        panelFps = view.findViewById(R.id.hudFpsValue)
        panelFpsSource = view.findViewById(R.id.hudFpsSource)
        panelTargetFps = view.findViewById(R.id.hudTargetFps)
        panelHz = view.findViewById(R.id.hudPanelHz)
        panelCpu = view.findViewById(R.id.hudCpu)
        panelRam = view.findViewById(R.id.hudRam)
        panelTemp = view.findViewById(R.id.hudTemp)
        panelFrameTime = view.findViewById(R.id.hudFrameTime)
        panelThermal = view.findViewById(R.id.hudThermal)
        panelNet = view.findViewById(R.id.hudNet)
        panelStatus = view.findViewById(R.id.hudStatus)
        panelBoostButton = view.findViewById(R.id.hudBtnBoost)

        sizeSlider = view.findViewById<com.google.android.material.slider.Slider>(R.id.hudSizeSlider).apply {
            value = OverlayGeometry.clampScale(overlayScale)
            addOnChangeListener { _, value, fromUser ->
                if (!fromUser) return@addOnChangeListener
                applyScale(value, persist = false)
            }
            addOnSliderTouchListener(object : com.google.android.material.slider.Slider.OnSliderTouchListener {
                override fun onStartTrackingTouch(slider: com.google.android.material.slider.Slider) {}
                override fun onStopTrackingTouch(slider: com.google.android.material.slider.Slider) {
                    applyScale(slider.value, persist = true)
                }
            })
        }
        sizeValueLabel = view.findViewById<TextView>(R.id.hudSizeValue).apply {
            text = "${(overlayScale * 100).roundToInt()}%"
        }
        view.findViewById<View>(R.id.hudSizeUp).setOnClickListener {
            // clampScale snaps, so ten taps land on exactly 1.0 and the slider never gets a
            // value that is off its step grid.
            applyScale(overlayScale + OverlayGeometry.SCALE_STEP, persist = true)
            sizeSlider?.value = OverlayGeometry.clampScale(overlayScale)
        }
        view.findViewById<View>(R.id.hudSizeDown).setOnClickListener {
            applyScale(overlayScale - OverlayGeometry.SCALE_STEP, persist = true)
            sizeSlider?.value = OverlayGeometry.clampScale(overlayScale)
        }

        view.findViewById<View>(R.id.hudBtnCollapse).setOnClickListener { togglePanel() }
        view.findViewById<View>(R.id.hudBtnBoost).setOnClickListener {
            val pkg = selectedPackage ?: return@setOnClickListener
            if (SessionSupervisor.isActive()) {
                SessionSupervisor.end(this, this)
            } else {
                runBoost(pkg, automatic = false)
            }
        }
        view.findViewById<View>(R.id.hudSizeUp).setOnLongClickListener {
            setStatus("Bubble size ${(overlayScale * 100).roundToInt()}%. Drag the bubble to move it.")
            true
        }
        view.findViewById<View>(R.id.hudBtnRestore).setOnClickListener {
            setStatus("Restoring game mode, DND and DNS…")
            SessionSupervisor.end(this, this)
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = clampPanelX(prefs.getInt(BoostPreferences.KEY_OVERLAY_X, defaultBubbleX()))
            y = clampPanelY(prefs.getInt(BoostPreferences.KEY_OVERLAY_Y, defaultBubbleY()))
        }
        try {
            windowManager?.addView(view, params)
        } catch (_: Throwable) {
            return
        }
        panelParams = params
        panelView = view
        view.post { positionPanel(view, params) }
        refreshGameHeader()
        renderFps()
        setStatus(
            if (SessionSupervisor.isActive()) "Boost active."
            else "Tap Boost to apply the saved plan for this game."
        )
    }

    private fun positionPanel(view: View, params: WindowManager.LayoutParams) {
        if (view.width == 0 || view.height == 0) return
        val screenW = resources.displayMetrics.widthPixels
        val screenH = resources.displayMetrics.heightPixels
        val rightSide = params.x > screenW / 2
        params.x = if (rightSide) {
            (screenW - view.width - dp(10)).coerceAtLeast(0)
        } else {
            dp(10)
        }
        params.y = params.y.coerceIn(0, (screenH - view.height - dp(10)).coerceAtLeast(0))
        safeUpdate(view, params)
    }

    private fun hidePanel() {
        val view = panelView ?: return
        try {
            if (view.parent != null) windowManager?.removeView(view)
        } catch (_: Throwable) {
        }
        panelView = null
        panelParams = null
        panelFps = null
        panelCpu = null
        panelRam = null
        panelTemp = null
        panelFrameTime = null
        panelThermal = null
        panelNet = null
        panelStatus = null
        panelBoostButton = null
        sizeSlider = null
        sizeValueLabel = null
    }

    private fun hideOverlayWindows() {
        hidePanel()
        hideBubble()
    }

    private fun hideBubble() {
        val view = bubbleView ?: return
        try {
            if (view.parent != null) windowManager?.removeView(view)
        } catch (_: Throwable) {
        }
        bubbleView = null
        bubbleParams = null
        bubbleValue = null
        bubbleUnit = null
        bubbleBar = null
        bubbleDot = null
    }

    // ── Telemetry ────────────────────────────────────────────────────────────────

    private fun scheduleFpsTicks() {
        fpsHandler?.removeCallbacks(fpsTick)
        fpsHandler?.post(fpsTick)
    }

    private fun restartFpsPoller() {
        lastFps = null
        lastFpsSource = null
        renderFps()
        scheduleFpsTicks()
    }

    /**
     * Reads the selected game's frame rate; never another app's.
     *
     * The bubble shows a number whenever the HUD is on and the selected game is the app in
     * front, whether or not a boost session has been started yet. The last foreground
     * package is refreshed here (rather than only by the session supervisor) so the reading
     * cannot lag behind the user opening the game.
     */
    private fun pollFps() {
        val pkg = selectedPackage ?: return
        if (!PrivilegedShell.shizukuReady()) {
            lastFps = null
            lastFpsSource = null
            mainHandler.post {
                setStatus("Live FPS needs Shizuku. Start Shizuku, grant access, then reopen the HUD.")
                renderFps()
            }
            return
        }
        // The Shizuku call blocks for up to a few seconds; keep it off the FPS thread too so a
        // slow dump can never stack up behind its own interval.
        Thread {
            // The session supervisor already polls the foreground app every 1.5s; reusing its
            // answer keeps this thread to one SurfaceFlinger query per tick.
            val foreground = lastForeground ?: ForegroundApp.current(this)
            val inFront = foreground == null || foreground == pkg ||
                foreground == packageName || foreground == "com.android.systemui" ||
                foreground == "com.android.launcher"
            if (!inFront) {
                lastFps = null
                lastFpsSource = null
                mainHandler.post { renderFps() }
                return@Thread
            }
            val cachedLayer = prefs.getString(BoostPreferences.layerKey(pkg), null)
            val reading = SurfaceFlingerFpsMonitor.read(pkg, cachedLayer)
            if (reading?.layer != null && reading.layer != cachedLayer) {
                prefs.edit().putString(BoostPreferences.layerKey(pkg), reading.layer).apply()
            }
            val clamped = reading?.let { SurfaceFlingerFpsMonitor.clampToPanel(it.fps, panelHzValue) }
            mainHandler.post {
                if (pkg != selectedPackage) return@post
                lastFps = clamped
                lastFpsSource = reading?.source
                if (hudVisible) {
                    setStatus(
                        when {
                            clamped != null && reading != null ->
                                "${appLabel(pkg)} • measured from ${reading.source.name.lowercase()}"
                            else -> "Waiting for fresh frame data from ${appLabel(pkg)}."
                        }
                    )
                }
                renderFps()
            }
        }.apply { isDaemon = true }.start()
    }

    private fun pollTelemetry() {
        if (!hudVisible || (panelView == null && bubbleView == null)) return
        if (!isInteractive()) return
        val pkg = selectedPackage
        val panelHz = DeviceMetrics.panelHz(this)
        panelHzValue = panelHz
        val snapshot = DeviceMetrics.snapshot(this, panelHz)
        val frameMs = lastFps?.takeIf { it > 0 }?.let { 1000f / it }
        mainHandler.post {
            if (pkg != selectedPackage) return@post
            panelHzValue = panelHz
            panelCpu?.text = snapshot.cpuPercent?.let { "$it%" } ?: "—"
            panelRam?.text = snapshot.ramUsedPercent?.let { "$it%" } ?: "—"
            panelTemp?.text = snapshot.batteryTempC?.let { "${it.roundToInt()}°C" } ?: "—"
            panelThermal?.text = snapshot.thermalLabel
            panelNet?.text = snapshot.netKbps?.let { formatNet(it) } ?: "—"
            panelFrameTime?.text = frameMs?.let { "%.1f ms".format(it) } ?: "—"
            tintThermal(snapshot.thermalStatus)
            updateQuickStats()
        }
    }

    private fun isInteractive(): Boolean = try {
        val pm = getSystemService(POWER_SERVICE) as android.os.PowerManager
        pm.isInteractive
    } catch (_: Throwable) {
        true
    }

    private fun updateQuickStats() {
        if (panelView == null) {
            bubbleDot?.visibility = if (lastFps != null) View.VISIBLE else View.INVISIBLE
        }
    }

    private fun tintThermal(status: Int) {
        val color = when (status) {
            0 -> ContextCompat.getColor(this, R.color.hud_good)
            1 -> ContextCompat.getColor(this, R.color.hud_warm)
            2 -> ContextCompat.getColor(this, R.color.hud_hot)
            else -> ContextCompat.getColor(this, R.color.hud_critical)
        }
        panelThermal?.setTextColor(color)
    }

    // ── Rendering ───────────────────────────────────────────────────────────────

    private fun renderFps() {
        val fpsText = lastFps?.toString() ?: "—"
        bubbleValue?.text = fpsText
        panelFps?.text = fpsText
        panelFpsSource?.text = when (lastFpsSource) {
            SurfaceFlingerFpsMonitor.Source.TIMESTATS -> "FPS · SurfaceFlinger"
            SurfaceFlingerFpsMonitor.Source.LATENCY -> "FPS · layer latency"
            null -> "FPS"
        }
        val hz = panelHzValue.coerceAtLeast(30)
        val target = lastFps ?: 0
        val fraction = (target.toFloat() / hz.toFloat()).coerceIn(0f, 1f)
        bubbleBar?.let { bar ->
            val trackWidth = OverlayGeometry.bubbleType(bubbleEdgePx(), resources.displayMetrics.density).barWidthPx
            val params = bar.layoutParams ?: return@let
            params.width = (trackWidth * fraction).roundToInt()
            bar.layoutParams = params
            bar.background = GradientDrawable().apply {
                cornerRadius = dp(2).toFloat()
                setColor(
                    if (fraction > 0.9f) ContextCompat.getColor(this@GameSpaceService, R.color.hud_good)
                    else if (fraction > 0.6f) ContextCompat.getColor(this@GameSpaceService, R.color.hud_warm)
                    else ContextCompat.getColor(this@GameSpaceService, R.color.hud_hot)
                )
            }
        }
        bubbleDot?.visibility = when {
            lastFps != null -> View.VISIBLE
            else -> View.INVISIBLE
        }
        bubbleUnit?.text = "FPS"
        val measured = lastFps
        if (panelFps != null) {
            val color = when {
                measured == null -> ContextCompat.getColor(this, R.color.hud_muted)
                measured >= hz * 0.9 -> ContextCompat.getColor(this, R.color.hud_good)
                measured >= hz * 0.6 -> ContextCompat.getColor(this, R.color.hud_warm)
                else -> ContextCompat.getColor(this, R.color.hud_hot)
            }
            panelFps?.setTextColor(color)
        }
        bubbleView?.findViewById<View>(R.id.hudBubble)?.contentDescription =
            if (lastFps == null) "Game Space bubble, FPS unavailable. Tap for controls."
            else "Game Space bubble, $lastFps frames per second. Tap for controls."
    }

    private fun refreshGameHeader() {
        val pkg = selectedPackage ?: return
        val label = appLabel(pkg)
        panelGameName?.text = label
        panelGameIcon?.setImageDrawable(appIcon(pkg))
        val plan = BoostPlanStore.load(perGamePrefs, pkg)
        panelTargetFps?.text = plan.fps.toString()
        panelHz?.text = "panel $panelHzValue Hz"
        panelStatePill?.text = if (SessionSupervisor.isActive()) "LIVE" else "IDLE"
        bubbleUnit?.text = "FPS"
    }

    @Volatile
    private var lastStatus: String = ""

    /**
     * Updates the HUD status line. Repeated identical messages (the FPS poll runs every second)
     * are dropped so the panel does not repaint and the audit log does not fill with noise.
     */
    private fun setStatus(message: String) {
        if (message == lastStatus) return
        lastStatus = message
        mainHandler.post {
            panelStatus?.text = message
            CommandLog.add(CommandLog.Level.INFO, "HUD", message, selectedPackage, context = this)
        }
    }

    private fun formatNet(kbps: Long): String = when {
        kbps >= 1000 -> "%.1f Mb/s".format(kbps / 1000.0)
        else -> "$kbps kb/s"
    }

    // ── Window helpers ──────────────────────────────────────────────────────────

    private fun safeUpdate(view: View?, params: WindowManager.LayoutParams?) {
        if (view == null || params == null) return
        try {
            windowManager?.updateViewLayout(view, params)
        } catch (_: Throwable) {
        }
    }

    /**
     * An inflater bound to the overlay theme.
     *
     * A Service has no Activity theme attached, so `LayoutInflater.from(this)` cannot resolve
     * the Material theme attributes that MaterialCardView and MaterialButton require. Binding
     * the theme explicitly is what makes the HUD inflatable outside the app's UI.
     */
    private fun overlayInflater(): LayoutInflater =
        LayoutInflater.from(this).cloneInContext(android.view.ContextThemeWrapper(this, R.style.Theme_FpsChanger_Overlay))

    private fun screenWidth() = resources.displayMetrics.widthPixels
    private fun screenHeight() = resources.displayMetrics.heightPixels
    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

    private fun defaultBubbleX() = (screenWidth() - bubbleWindowPx() - dp(12)).coerceAtLeast(dp(12))
    private fun defaultBubbleY() = dp(140)

    /**
     * Position clamp.
     *
     * Uses the view's measured size when it has one and the geometric size otherwise, so a
     * clamp during the first frame (before layout) still respects the real bubble edge rather
     * than the old 78dp constant.
     */
    private fun clampX(x: Int): Int = overlayBounds().clampX(x)

    private fun clampY(y: Int): Int = overlayBounds().clampY(y)

    private fun overlayBounds(): OverlayGeometry.Bounds {
        val edge = bubbleView?.width?.takeIf { it > 0 } ?: bubbleWindowPx()
        return OverlayGeometry.bounds(
            displayWidth = screenWidth(),
            displayHeight = screenHeight(),
            viewWidth = edge,
            viewHeight = edge,
            marginPx = dp(8),
        )
    }

    private fun clampPanelX(x: Int): Int = x.coerceIn(0, (screenWidth() - dp(296)).coerceAtLeast(0))
    private fun clampPanelY(y: Int): Int = y.coerceIn(0, (screenHeight() - dp(120)).coerceAtLeast(0))

    // ── Notification ────────────────────────────────────────────────────────────

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Game Space HUD", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Floating FPS HUD and game-only boost session."
                setShowBadge(false)
            }
        )
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= 34) {
            try {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } catch (_: Throwable) {
                startForeground(NOTIFICATION_ID, notification)
            }
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(active: Boolean): Notification {
        val open = PendingIntent.getActivity(
            this,
            REQUEST_OPEN,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val restore = PendingIntent.getService(
            this,
            REQUEST_RESTORE,
            Intent(this, GameSpaceService::class.java).setAction(ACTION_RESTORE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this,
            REQUEST_STOP,
            Intent(this, GameSpaceService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val toggleHud = PendingIntent.getService(
            this,
            REQUEST_TOGGLE_HUD,
            Intent(this, GameSpaceService::class.java).setAction(
                if (hudVisible) ACTION_HIDE_OVERLAY else ACTION_ENABLE_OVERLAY
            ),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val passthrough = PendingIntent.getService(
            this,
            REQUEST_PASSTHROUGH,
            Intent(this, GameSpaceService::class.java).setAction(ACTION_TOGGLE_PASSTHROUGH),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val pkg = selectedPackage
        val label = if (pkg != null) appLabel(pkg) else "no game selected"
        val fps = lastFps?.let { "$it FPS" }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_game_space_24)
            .setContentTitle(if (active) "Gaming • $label" else "Game Space HUD is on")
            .setContentText(
                when {
                    active && fps != null -> "Live $fps • watching $label only"
                    active -> "Watching $label only"
                    else -> "Floating FPS HUD is ready. Watching $label."
                }
            )
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(
                R.drawable.ic_game_space_24,
                if (hudVisible) "Hide HUD" else "Show HUD",
                toggleHud
            )
            .addAction(
                R.drawable.ic_game_space_24,
                if (passThrough) "Bubble: taps through" else "Bubble: taps itself",
                passthrough
            )
            .addAction(R.drawable.ic_restart_24, "Restore", restore)
            .addAction(R.drawable.ic_close_24, "Stop", stop)
            .build()
    }

    private fun updateNotification(active: Boolean) {
        try {
            val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            manager.notify(NOTIFICATION_ID, buildNotification(active))
        } catch (_: Throwable) {
        }
    }

    /**
     * Inflates a HUD layout exactly as the overlay does and resolves its ids.
     *
     * Unit tests use this to catch an inflation or id mismatch that would crash the overlay on
     * a real device; it is a no-op shell of the real inflate path otherwise.
     */
    internal fun windowManagerViewForTest(layoutId: Int): View? = try {
        // Same themed inflater the real window uses, so a missing theme attribute fails here
        // rather than on a user's phone.
        overlayInflater().inflate(layoutId, null, false)
    } catch (t: Throwable) {
        android.util.Log.e("GameSpaceService", "HUD inflate failed for $layoutId", t)
        null
    }

    private fun appLabel(packageName: String): String = try {
        packageManager.getApplicationInfo(packageName, 0).loadLabel(packageManager).toString()
    } catch (_: Throwable) {
        packageName.substringAfterLast('.').ifBlank { packageName }
    }

    private fun appIcon(packageName: String) = try {
        packageManager.getApplicationInfo(packageName, 0).loadIcon(packageManager)
    } catch (_: Throwable) {
        getDrawable(android.R.drawable.sym_def_app_icon)
    }
}
