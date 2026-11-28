package official.fps.changer

import android.Manifest
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import rikka.shizuku.Shizuku
import kotlin.math.abs
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    private enum class Preset { LOW, BALANCED, KEEP }
    private enum class GameKind { ROBLOX, MOBILE_LEGENDS, OTHER }

    private data class GameTarget(
        val name: String,
        val packageName: String,
        val kind: GameKind,
        val icon: Drawable?,
    )

    private companion object {
        const val ROBLOX = "com.roblox.client"
        const val MOBILE_LEGENDS = "com.mobile.legends"
        const val FILE_TMP = "/data/local/tmp/ClientAppSettings.json"
        val SCALE_LABELS = mapOf(
            "disable" to "100%",
            "0.9" to "90%",
            "0.8" to "80%",
            "0.7" to "70%",
        )
    }

    // Views
    private lateinit var bottomNavigation: BottomNavigationView
    private lateinit var screenHome: View
    private lateinit var screenBooster: View
    private lateinit var screenSettings: View
    private lateinit var screenAbout: View
    private lateinit var homeGameIcon: ImageView
    private lateinit var homeGameName: TextView
    private lateinit var homeGamePackage: TextView
    private lateinit var homeLiveFps: TextView
    private lateinit var homeLiveHint: TextView
    private lateinit var homeTargetFps: TextView
    private lateinit var homePanelHz: TextView
    private lateinit var homeShellBadge: TextView
    private lateinit var homeShellStatus: TextView
    private lateinit var homeShellDot: View
    private lateinit var homeHudDot: View
    private lateinit var homeDeviceInfo: TextView
    private lateinit var homeGameSpaceStatus: TextView
    private lateinit var btnHomeBoost: MaterialButton
    private lateinit var btnHomeChooseGame: MaterialButton
    private lateinit var btnHomeShell: MaterialButton
    private lateinit var btnHomeHud: MaterialButton
    private lateinit var btnHomeOpenBooster: MaterialButton
    private lateinit var statCpu: TextView
    private lateinit var statBattery: TextView
    private lateinit var statThermal: TextView
    private lateinit var statDisplay: TextView
    private lateinit var switchHudHome: MaterialSwitch
    private lateinit var switchGameSpace: MaterialSwitch
    private lateinit var switchAutoBoost: MaterialSwitch
    private lateinit var switchPerformancePriority: MaterialSwitch
    private lateinit var settingsGameSpaceStatus: TextView
    private lateinit var settingsThermalInfo: TextView
    private lateinit var settingsShellInfo: TextView
    private lateinit var settingsVersion: TextView
    private lateinit var btnOverlayPermission: MaterialButton
    private lateinit var btnUsagePermission: MaterialButton
    private lateinit var btnNotificationPermission: MaterialButton
    private lateinit var btnBatterySettings: MaterialButton
    private lateinit var btnChooseGame: MaterialButton
    private lateinit var selectedGameIcon: ImageView
    private lateinit var selectedGameName: TextView
    private lateinit var selectedGamePackage: TextView
    private lateinit var fpsSlider: Slider
    private lateinit var fpsSelectionLabel: TextView
    private lateinit var scaleToggle: MaterialButtonToggleGroup
    private lateinit var logView: TextView
    private lateinit var screenInfoView: TextView
    private lateinit var gameGuideView: TextView
    private lateinit var actionHintView: TextView
    private lateinit var stepList: View
    private lateinit var performanceSettings: View
    private lateinit var robloxControls: View
    private lateinit var presetToggle: MaterialButtonToggleGroup
    private lateinit var btnApplyLaunch: MaterialButton
    private lateinit var btnApply: MaterialButton
    private lateinit var btnReset: MaterialButton
    private lateinit var btnStatus: MaterialButton
    private lateinit var optionBackgroundAppsHint: TextView
    private lateinit var switchGameMode: MaterialSwitch
    private lateinit var switchPreferPerformance: MaterialSwitch
    private lateinit var switchPrioritize: MaterialSwitch
    private lateinit var switchStopBackground: MaterialSwitch
    private lateinit var switchDnd: MaterialSwitch
    private lateinit var switchDns: MaterialSwitch
    private lateinit var switchWakeLock: MaterialSwitch
    private lateinit var switchAnimations: MaterialSwitch
    private lateinit var switchRefresh: MaterialSwitch
    private lateinit var switchWifiScan: MaterialSwitch
    private lateinit var switchCompile: MaterialSwitch
    private lateinit var switchTrimMemory: MaterialSwitch
    private lateinit var homeBubbleSize: com.google.android.material.slider.Slider
    private lateinit var homeBubbleSizeValue: TextView
    private lateinit var switchPassThrough: MaterialSwitch
    private lateinit var deckContainer: View
    private lateinit var consoleCount: TextView
    private lateinit var btnShareConsole: MaterialButton
    private lateinit var btnClearConsole: MaterialButton

    private var prefLabelRoblox: String = "Low graphics"
    private var validationNotice: String? = null
    private var gameTargets: List<GameTarget> = emptyList()
    private lateinit var selectedTarget: GameTarget
    private var currentRefreshHz = 60
    private var maxSupportedHz = 60
    private var activeScreen: View? = null
    private var pendingGameSpaceEnable = false
    private var syncingUi = false

    private val mainHandler = Handler(Looper.getMainLooper())
    private val gamePreferences by lazy { getSharedPreferences(BoostPreferences.PER_GAME_STORE, MODE_PRIVATE) }
    private val gameSpacePreferences by lazy { getSharedPreferences(BoostPreferences.GAME_SPACE_STORE, MODE_PRIVATE) }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (pendingGameSpaceEnable) {
            if (!granted) {
                settingsGameSpaceStatus.text =
                    "Notification permission was declined. The HUD can still run; Android may hide its notice in system controls."
            }
            activateGameSpace()
        } else {
            updateGameSpaceUi()
        }
    }

    private val permListener = Shizuku.OnRequestPermissionResultListener { _, result ->
        log(
            if (result == PackageManager.PERMISSION_GRANTED) "Shizuku permission granted."
            else "Shizuku permission denied."
        )
        updateShellUi()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        CommandLog.install(this)
        setContentView(R.layout.activity_main)
        bindViews()
        applyInsets()

        bottomNavigation.setOnItemSelectedListener { item ->
            navigateTo(
                when (item.itemId) {
                    R.id.navBooster -> screenBooster
                    R.id.navSettings -> screenSettings
                    R.id.navAbout -> screenAbout
                    else -> screenHome
                }
            )
            true
        }
        bindActions()

        updateDisplayRates()
        gameTargets = findGameTargets()
        val savedPackage = gameSpacePreferences.getString(BoostPreferences.KEY_SELECTED_PACKAGE, null)
        selectedTarget = gameTargets.firstOrNull { it.packageName == savedPackage }
            ?: chooseDefaultTarget()
            ?: GameTarget("No installed games", "", GameKind.OTHER, null)
        gameSpacePreferences.edit()
            .putString(BoostPreferences.KEY_SELECTED_PACKAGE, selectedTarget.packageName)
            .apply()

        activeScreen = screenHome
        bottomNavigation.selectedItemId = R.id.navHome

        switchGameSpace.isChecked = gameSpacePreferences.getBoolean(BoostPreferences.KEY_ENABLED, false)
        switchHudHome.isChecked = switchGameSpace.isChecked
        switchAutoBoost.isChecked = gameSpacePreferences.getBoolean(BoostPreferences.KEY_AUTO_BOOST, true)
        switchPerformancePriority.isChecked =
            gameSpacePreferences.getBoolean(BoostPreferences.KEY_PERFORMANCE_PRIORITY, true)

        Shizuku.addRequestPermissionResultListener(permListener)
        PrivilegedShell.detectRoot { mainHandler.post { updateShellUi() } }
        loadSelectedPlanIntoUi()
        updateSelectedGameUi()
        updateGameSpaceUi()
        updateShellUi()

        if (gameTargets.isEmpty()) {
            log("No games found. Install a game, then reopen FPSMAXXING.")
        } else {
            log("Ready. ${selectedTarget.name} selected. Commands apply to this package only.")
        }
    }

    override fun onResume() {
        super.onResume()
        if (!::selectedGameIcon.isInitialized) return
        updateDisplayRates()
        updateSelectedGameUi()
        updateDeviceInfo()
        updateGameSpaceUi()
        updateShellUi()
        renderCommandLog()
        if (pendingGameSpaceEnable) continuePendingGameSpaceSetup()
        else if (gameSpacePreferences.getBoolean(BoostPreferences.KEY_ENABLED, false) &&
            hasOverlayPermission() && hasUsageAccess()
        ) {
            startHudService()
        }
        startHomeTelemetry()
        startConsoleRefresh()
    }

    override fun onPause() {
        super.onPause()
        mainHandler.removeCallbacks(homeTelemetry)
        stopConsoleRefresh()
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(permListener)
        // The floating HUD outlives this screen; only a user action turns it off.
        if (gameSpacePreferences.getBoolean(BoostPreferences.KEY_ENABLED, false) &&
            hasOverlayPermission() && hasUsageAccess()
        ) {
            startHudService()
        }
        super.onDestroy()
    }

    // ── View wiring ──────────────────────────────────────────────────────────────

    private fun bindViews() {
        bottomNavigation = findViewById(R.id.bottomNavigation)
        screenHome = findViewById(R.id.screenHome)
        screenBooster = findViewById(R.id.screenBooster)
        screenSettings = findViewById(R.id.screenSettings)
        screenAbout = findViewById(R.id.screenAbout)

        homeGameIcon = findViewById(R.id.homeGameIcon)
        homeGameName = findViewById(R.id.homeGameName)
        homeGamePackage = findViewById(R.id.homeGamePackage)
        homeLiveFps = findViewById(R.id.homeLiveFps)
        homeLiveHint = findViewById(R.id.homeLiveHint)
        homeTargetFps = findViewById(R.id.homeTargetFps)
        homePanelHz = findViewById(R.id.homePanelHz)
        homeShellBadge = findViewById(R.id.homeShellBadge)
        homeShellStatus = findViewById(R.id.homeShellStatus)
        homeShellDot = findViewById(R.id.homeShellDot)
        homeHudDot = findViewById(R.id.homeHudDot)
        homeDeviceInfo = findViewById(R.id.homeDeviceInfo)
        homeGameSpaceStatus = findViewById(R.id.homeGameSpaceStatus)
        btnHomeBoost = findViewById(R.id.btnHomeBoost)
        btnHomeChooseGame = findViewById(R.id.btnHomeChooseGame)
        btnHomeShell = findViewById(R.id.btnHomeShell)
        btnHomeHud = findViewById(R.id.btnHomeHud)
        btnHomeOpenBooster = findViewById(R.id.btnHomeOpenBooster)
        statCpu = findViewById(R.id.statCpu)
        statBattery = findViewById(R.id.statBattery)
        statThermal = findViewById(R.id.statThermal)
        statDisplay = findViewById(R.id.statDisplay)
        switchHudHome = findViewById(R.id.switchHudHome)
        switchGameSpace = findViewById(R.id.switchGameSpace)
        switchAutoBoost = findViewById(R.id.switchAutoBoost)
        switchPerformancePriority = findViewById(R.id.switchPerformancePriority)
        settingsGameSpaceStatus = findViewById(R.id.settingsGameSpaceStatus)
        settingsThermalInfo = findViewById(R.id.settingsThermalInfo)
        settingsShellInfo = findViewById(R.id.settingsShellInfo)
        settingsVersion = findViewById(R.id.settingsVersion)
        btnOverlayPermission = findViewById(R.id.btnOverlayPermission)
        btnUsagePermission = findViewById(R.id.btnUsagePermission)
        btnNotificationPermission = findViewById(R.id.btnNotificationPermission)
        btnBatterySettings = findViewById(R.id.btnBatterySettings)
        btnChooseGame = findViewById(R.id.btnChooseGame)
        selectedGameIcon = findViewById(R.id.selectedGameIcon)
        selectedGameName = findViewById(R.id.selectedGameName)
        selectedGamePackage = findViewById(R.id.selectedGamePackage)
        fpsSlider = findViewById(R.id.fpsSlider)
        fpsSelectionLabel = findViewById(R.id.fpsSelectionLabel)
        scaleToggle = findViewById(R.id.scaleToggle)
        logView = findViewById(R.id.logView)
        screenInfoView = findViewById(R.id.screenInfoView)
        gameGuideView = findViewById(R.id.gameGuideView)
        actionHintView = findViewById(R.id.actionHintView)
        stepList = findViewById(R.id.stepList)
        performanceSettings = findViewById(R.id.performanceSettings)
        robloxControls = findViewById(R.id.robloxControls)
        presetToggle = findViewById(R.id.presetToggle)
        btnApplyLaunch = findViewById(R.id.btnApplyLaunch)
        btnApply = findViewById(R.id.btnApply)
        btnReset = findViewById(R.id.btnReset)
        btnStatus = findViewById(R.id.btnStatus)
        optionBackgroundAppsHint = findViewById(R.id.optionBackgroundAppsHint)
        switchGameMode = findViewById(R.id.switchGameMode)
        switchPreferPerformance = findViewById(R.id.switchPreferPerformance)
        switchPrioritize = findViewById(R.id.switchPrioritize)
        switchStopBackground = findViewById(R.id.switchStopBackground)
        switchDnd = findViewById(R.id.switchDnd)
        switchDns = findViewById(R.id.switchDns)
        switchWakeLock = findViewById(R.id.switchWakeLock)
        switchAnimations = findViewById(R.id.switchAnimations)
        switchRefresh = findViewById(R.id.switchRefresh)
        switchWifiScan = findViewById(R.id.switchWifiScan)
        switchCompile = findViewById(R.id.switchCompile)
        switchTrimMemory = findViewById(R.id.switchTrimMemory)
        homeBubbleSize = findViewById(R.id.homeBubbleSize)
        homeBubbleSizeValue = findViewById(R.id.homeBubbleSizeValue)
        switchPassThrough = findViewById(R.id.switchPassThrough)
        deckContainer = findViewById(R.id.deckContainer)
        consoleCount = findViewById(R.id.consoleCount)
        btnShareConsole = findViewById(R.id.btnShareConsole)
        btnClearConsole = findViewById(R.id.btnClearConsole)

        settingsVersion.text = "FPSMAXXING v${packageVersionName()} • Shizuku ADB shell • no root needed"
    }

    private fun applyInsets() {
        val root = findViewById<View>(R.id.root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
    }

    private fun bindActions() {
        btnHomeBoost.setOnClickListener { applySelectedGame(launchAfter = true) }
        btnHomeChooseGame.setOnClickListener { showGamePicker() }
        btnHomeOpenBooster.setOnClickListener { bottomNavigation.selectedItemId = R.id.navBooster }
        btnHomeHud.setOnClickListener { toggleHud(!switchGameSpace.isChecked) }
        btnHomeShell.setOnClickListener { requestShizukuOrExplain() }
        btnChooseGame.setOnClickListener { showGamePicker() }
        btnApplyLaunch.setOnClickListener { applySelectedGame(launchAfter = true) }
        btnApply.setOnClickListener { applySelectedGame(launchAfter = false) }
        btnReset.setOnClickListener { restoreSelectedGame() }
        btnStatus.setOnClickListener { showStatus() }
        btnBatterySettings.setOnClickListener { openBatterySettings() }
        findViewById<View>(R.id.btnMatchHz).setOnClickListener { matchDisplayHz() }
        findViewById<View>(R.id.btnCommandLog).setOnClickListener { showCommandLog() }
        btnShareConsole.setOnClickListener { shareConsole() }
        btnClearConsole.setOnClickListener {
            CommandLog.clear()
            renderCommandLog()
            log("Console cleared.")
        }
        btnOverlayPermission.setOnClickListener { openOverlayPermissionSettings() }
        btnUsagePermission.setOnClickListener { openUsagePermissionSettings() }
        btnNotificationPermission.setOnClickListener { requestOrOpenNotificationSettings() }

        listOf(
            R.id.fpsChip30 to 60, R.id.fpsChip60 to 90, R.id.fpsChip90 to 120,
            R.id.fpsChip120 to 144, R.id.fpsChip144 to 165, R.id.fpsChip165 to 180,
            R.id.fpsChip180 to 240
        ).forEach { (id, fps) ->
            findViewById<View>(id).setOnClickListener { selectFps(fps) }
        }

        fpsSlider.addOnChangeListener { _, value, fromUser ->
            if (!fromUser) return@addOnChangeListener
            val fps = BoostPlan.FPS_VALUES.getOrElse(value.roundToInt()) { 60 }
            fpsSelectionLabel.text = "Target $fps FPS"
            saveCurrentPlan()
        }

        scaleToggle.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked || syncingUi) return@addOnButtonCheckedListener
            saveCurrentPlan()
        }

        switchGameSpace.setOnCheckedChangeListener { _, checked ->
            if (syncingUi) return@setOnCheckedChangeListener
            toggleHud(checked)
        }
        homeBubbleSize.value = OverlayGeometry.clampScale(
            gameSpacePreferences.getFloat(BoostPreferences.KEY_OVERLAY_SCALE, BoostPreferences.OVERLAY_SCALE_DEFAULT)
        )
        homeBubbleSizeValue.text = "${(homeBubbleSize.value * 100).roundToInt()}%"
        homeBubbleSize.addOnChangeListener { _, value, fromUser ->
            if (!fromUser) return@addOnChangeListener
            homeBubbleSizeValue.text = "${(value * 100).roundToInt()}%"
            gameSpacePreferences.edit().putFloat(BoostPreferences.KEY_OVERLAY_SCALE, value).apply()
            // Throttled: dragging the slider changes the value on every pixel, and the service
            // only needs the last one. An unthrottled startForegroundService per pixel is both
            // wasteful and slow enough to feel like the slider is stuck.
            homeBubbleSize.removeCallbacks(hudPreferencePush)
            homeBubbleSize.postDelayed(hudPreferencePush, 180L)
        }
        switchPassThrough.isChecked = gameSpacePreferences.getBoolean(BoostPreferences.KEY_OVERLAY_PASSTHROUGH, false)
        switchPassThrough.setOnCheckedChangeListener { _, checked ->
            if (syncingUi) return@setOnCheckedChangeListener
            gameSpacePreferences.edit().putBoolean(BoostPreferences.KEY_OVERLAY_PASSTHROUGH, checked).apply()
            notifyServiceSelection()
            log(
                if (checked) "Bubble set to tap-through: the game receives every touch."
                else "Bubble accepts touch again."
            )
        }
        switchHudHome.setOnCheckedChangeListener { _, checked ->
            if (syncingUi) return@setOnCheckedChangeListener
            toggleHud(checked)
        }
        switchAutoBoost.setOnCheckedChangeListener { _, checked ->
            gameSpacePreferences.edit().putBoolean(BoostPreferences.KEY_AUTO_BOOST, checked).apply()
        }
        switchPerformancePriority.setOnCheckedChangeListener { _, checked ->
            gameSpacePreferences.edit().putBoolean(BoostPreferences.KEY_PERFORMANCE_PRIORITY, checked).apply()
            saveCurrentPlan()
        }
        listOf(
            switchGameMode, switchPreferPerformance, switchPrioritize, switchStopBackground,
            switchDnd, switchDns, switchWakeLock, switchAnimations, switchRefresh,
            switchWifiScan, switchCompile, switchTrimMemory
        ).forEach { toggle ->
            toggle.setOnCheckedChangeListener { _, _ -> if (!syncingUi) saveCurrentPlan() }
        }
        presetToggle.addOnButtonCheckedListener { _, _, isChecked ->
            if (!isChecked || syncingUi) return@addOnButtonCheckedListener
            when (presetToggle.checkedButtonId) {
                R.id.btnPresetBalanced -> prefLabelRoblox = "Balanced"
                R.id.btnPresetKeep -> prefLabelRoblox = "Keep"
                else -> prefLabelRoblox = "Low graphics"
            }
            saveCurrentPlan()
        }
        fpsSlider.addOnChangeListener { _, _, fromUser ->
            if (fromUser) log("Saved ${currentPlanFromUi().fps} FPS target for ${selectedTarget.name}.")
        }
    }

    private fun navigateTo(target: View) {
        val previous = activeScreen
        if (previous === target) return
        activeScreen = target
        target.animate().cancel()
        target.visibility = View.VISIBLE
        target.alpha = 0f
        target.translationY = dp(8).toFloat()
        target.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(200L)
            .setInterpolator(AccelerateDecelerateInterpolator())
            .start()
        previous?.let {
            it.animate().cancel()
            it.animate()
                .alpha(0f)
                .setDuration(120L)
                .withEndAction {
                    it.visibility = View.GONE
                    it.alpha = 1f
                }
                .start()
        }
        updateDeviceInfo()
        updateShellUi()
    }

    // ── Home telemetry ───────────────────────────────────────────────────────────

    private val homeTelemetry = object : Runnable {
        override fun run() {
            refreshHomeStats()
            mainHandler.postDelayed(this, 2_000L)
        }
    }

    private fun startHomeTelemetry() {
        mainHandler.removeCallbacks(homeTelemetry)
        mainHandler.post(homeTelemetry)
    }

    private fun refreshHomeStats() {
        Thread {
            val snapshot = DeviceMetrics.snapshot(this, DeviceMetrics.panelHz(this))
            val liveFps = if (gameSpacePreferences.getBoolean(BoostPreferences.KEY_ENABLED, false) &&
                SessionSupervisor.activePackage == selectedTarget.packageName
            ) {
                SurfaceFlingerFpsMonitor.read(selectedTarget.packageName)?.fps
            } else null
            mainHandler.post {
                if (isFinishing) return@post
                statCpu.text = snapshot.cpuPercent?.let { "$it%" } ?: "—"
                statBattery.text = snapshot.batteryPercent?.let { "$it%" } ?: "—"
                statThermal.text = snapshot.thermalLabel
                statDisplay.text = "${snapshot.panelHz}Hz"
                homeLiveFps.text = liveFps?.toString() ?: "—"
                homeLiveHint.text = when {
                    liveFps != null -> "measured by SurfaceFlinger"
                    SessionSupervisor.activePackage == selectedTarget.packageName ->
                        "waiting for fresh frame data"
                    else -> "idle · start a boost session"
                }
                tintThermal(snapshot.thermalStatus)
            }
        }.apply { isDaemon = true }.start()
    }

    private fun tintThermal(status: Int) {
        val color = when (status) {
            0 -> ContextCompat.getColor(this, R.color.hud_good)
            1 -> ContextCompat.getColor(this, R.color.hud_warm)
            2 -> ContextCompat.getColor(this, R.color.hud_hot)
            else -> ContextCompat.getColor(this, R.color.hud_critical)
        }
        statThermal.setTextColor(color)
    }

    // ── Shell state ──────────────────────────────────────────────────────────────

    private fun updateShellUi() {
        if (!::homeShellStatus.isInitialized) return
        val ready = PrivilegedShell.shizukuReady()
        val binderAlive = try { Shizuku.pingBinder() } catch (_: Throwable) { false }
        val root = PrivilegedShell.rootReady()
        homeShellBadge.text = when {
            ready -> "Shell: ready"
            binderAlive -> "Shell: grant access"
            root -> "Shell: root"
            else -> "Shell: off"
        }
        homeShellDot.setBackgroundResource(
            if (ready || root) R.drawable.bg_dot_ok
            else R.drawable.bg_dot_warn
        )
        homeShellStatus.text = when {
            ready -> "Shizuku granted. Boost and FPS reads run as ADB shell."
            binderAlive -> "Shizuku is running. Tap Grant to allow FPSMAXXING."
            root -> "Root detected: libsu will be used as a fallback."
            else -> "Start Shizuku, then tap Grant to unlock boost + FPS."
        }
        btnHomeShell.text = when {
            ready -> "Ready"
            binderAlive -> "Grant"
            else -> "Grant"
        }
        btnHomeShell.isEnabled = !(ready || root)
        settingsShellInfo.text = "Shell: " +
            when {
                ready -> "Shizuku (ADB shell, uid 2000)"
                root -> "root (libsu)"
                binderAlive -> "Shizuku present, permission not granted"
                else -> "unavailable — start Shizuku"
            }
    }

    private fun requestShizukuOrExplain() {
        if (PrivilegedShell.shizukuReady()) {
            toastLog("Shizuku is already granted.")
            return
        }
        if (!PrivilegedShell.rootReady()) {
            log("Shizuku is not running. Open Shizuku, start it (Wireless ADB or root), then return here and tap Grant.")
        }
        try {
            Shizuku.requestPermission(11)
        } catch (t: Throwable) {
            log("Could not request Shizuku permission: ${t.message ?: "Shizuku not running"}.")
        }
    }

    // ── Plan persistence ─────────────────────────────────────────────────────────

    private fun currentPlanFromUi(): BoostPlan {
        val fps = BoostPlan.FPS_VALUES.getOrElse(fpsSlider.value.roundToInt()) { 60 }
        val scale = when (scaleToggle.checkedButtonId) {
            R.id.btnScale90 -> "0.9"
            R.id.btnScale80 -> "0.8"
            R.id.btnScale70 -> "0.7"
            else -> BoostPlan.SCALE_OFF
        }
        return BoostPlan(
            fps = fps,
            scale = scale,
            gameMode = switchGameMode.isChecked,
            preferPerformance = switchPreferPerformance.isChecked,
            doNotDisturb = switchDnd.isChecked,
            stopBackgroundApps = switchStopBackground.isChecked,
            freezeBackgroundApps = false,
            cloudflareDns = switchDns.isChecked,
            keepCpuAwake = switchWakeLock.isChecked,
            prioritizeGame = switchPrioritize.isChecked,
            disableAnimations = switchAnimations.isChecked,
            maxRefreshRate = switchRefresh.isChecked,
            disableWifiScan = switchWifiScan.isChecked,
            compileGame = switchCompile.isChecked,
            trimGameMemory = switchTrimMemory.isChecked,
        )
    }

    private fun saveCurrentPlan() {
        if (syncingUi) return
        val pkg = selectedTarget.packageName
        if (pkg.isBlank()) return
        BoostPlanStore.save(gamePreferences, pkg, currentPlanFromUi())
        gamePreferences.edit()
            .putString(BoostPreferences.planKey(pkg, "roblox_preset"), prefLabelRoblox)
            .apply()
        val compact = BoostPlan.FPS_VALUES.getOrElse(fpsSlider.value.roundToInt()) { 60 }
        homeTargetFps.text = compact.toString()
        notifyServiceSelection()
    }

    private fun loadSelectedPlanIntoUi() {
        syncingUi = true
        val plan = BoostPlanStore.load(gamePreferences, selectedTarget.packageName)
        val index = BoostPlan.FPS_VALUES.indexOf(plan.fps).takeIf { it >= 0 } ?: 1
        fpsSlider.value = index.coerceIn(0, BoostPlan.FPS_VALUES.size - 1).toFloat()
        fpsSelectionLabel.text = "Target ${plan.fps} FPS"
        scaleToggle.check(
            when (plan.scale) {
                "0.9" -> R.id.btnScale90
                "0.8" -> R.id.btnScale80
                "0.7" -> R.id.btnScale70
                else -> R.id.btnScale100
            }
        )
        switchGameMode.isChecked = plan.gameMode
        switchPreferPerformance.isChecked = plan.preferPerformance
        switchPrioritize.isChecked = plan.prioritizeGame
        switchStopBackground.isChecked = plan.stopBackgroundApps
        switchDnd.isChecked = plan.doNotDisturb
        switchDns.isChecked = plan.cloudflareDns
        switchWakeLock.isChecked = plan.keepCpuAwake
        switchAnimations.isChecked = plan.disableAnimations
        switchRefresh.isChecked = plan.maxRefreshRate
        switchWifiScan.isChecked = plan.disableWifiScan
        switchCompile.isChecked = plan.compileGame
        switchTrimMemory.isChecked = plan.trimGameMemory
        homeTargetFps.text = plan.fps.toString()
        optionBackgroundAppsHint.text = BackgroundApps.describe(this, selectedTarget.packageName)
        prefLabelRoblox = gamePreferences.getString(
            BoostPreferences.planKey(selectedTarget.packageName, "roblox_preset"),
            "Low graphics"
        ) ?: "Low graphics"
        when (prefLabelRoblox) {
            "Balanced" -> presetToggle.check(R.id.btnPresetBalanced)
            "Keep" -> presetToggle.check(R.id.btnPresetKeep)
            else -> presetToggle.check(R.id.btnPresetMax)
        }
        syncingUi = false
    }

    private fun selectFps(fps: Int) {
        val index = BoostPlan.FPS_VALUES.indexOf(fps)
        if (index < 0) return
        fpsSlider.value = index.toFloat()
        fpsSelectionLabel.text = "Target $fps FPS"
        saveCurrentPlan()
    }

    private fun matchDisplayHz() {
        val nearest = BoostPlan.FPS_VALUES.minByOrNull { abs(it - currentRefreshHz) } ?: 60
        selectFps(nearest)
        log("Set $nearest FPS, the closest choice to your ${currentRefreshHz} Hz display.")
    }

    // ── Apply / restore ──────────────────────────────────────────────────────────

    private fun applySelectedGame(launchAfter: Boolean) {
        val target = selectedTarget
        if (target.packageName.isBlank() || !isPackageInstalled(target.packageName)) {
            log("Choose an installed game first.")
            return
        }
        saveCurrentPlan()
        val plan = BoostPlanStore.load(gamePreferences, target.packageName)
        if (!PrivilegedShell.shizukuReady() && !PrivilegedShell.rootReady()) {
            val binderAlive = try { Shizuku.pingBinder() } catch (_: Throwable) { false }
            if (binderAlive) {
                // The permission prompt is the actual blocker: ask for it now so the user does
                // not have to hunt for the Grant button.
                requestShizukuOrExplain()
                log("Approve Shizuku's prompt, then tap Boost & Play again.")
            } else {
                log("Start Shizuku first (Wireless ADB or root), then tap Boost & Play again.")
            }
            return
        }
        setBusy(true)
        clearSteps()
        log("Boosting ${target.name} • ${plan.fps} FPS • ${SCALE_LABELS[plan.scale] ?: "100%"}")

        Thread {
            val report = runBoostBlocking(target.packageName, plan)
            if (target.kind == GameKind.ROBLOX) {
                writeRobloxPreset(target, plan)
            }
            mainHandler.post {
                setBusy(false)
                renderSteps(report)
                val hints = report.steps.filter { it.ok != null }
                    .joinToString(" · ") { (if (it.ok == true) "OK " else "FAIL ") + it.label }
                log(
                    if (report.anySuccess) "Done in ${report.durationMs} ms\n$hints"
                    else "Android did not accept a boost for this game.\n$hints"
                )
                renderCommandLog()
                updateGameSpaceUi()
                if (report.anySuccess) {
                    SessionSupervisor.begin(this, target.packageName, plan.keepCpuAwake, null)
                    // Bring the floating HUD up with the session so the live FPS is visible the
                    // moment the game opens, without asking the user to toggle anything twice.
                    if (!gameSpacePreferences.getBoolean(BoostPreferences.KEY_ENABLED, false) &&
                        hasOverlayPermission() && hasUsageAccess()
                    ) {
                        activateGameSpace()
                    } else {
                        startHudService()
                    }
                    updateGameSpaceUi()
                }
                if (launchAfter) launchTarget(target, plan)
            }
        }.apply { isDaemon = true }.start()
    }

    /** Runs the plan on this worker thread and returns the finished report. */
    private fun runBoostBlocking(packageName: String, plan: BoostPlan): BoostController.Report {
        var report: BoostController.Report? = null
        BoostController.apply(this, packageName, plan, listener = { step ->
            mainHandler.post { addStepRow(step) }
        }) { finished -> report = finished }
        return report ?: BoostController.Report(packageName, emptyList(), 0L)
    }

    private fun restoreSelectedGame() {
        val target = selectedTarget
        if (target.packageName.isBlank()) {
            log("Choose an installed game first.")
            return
        }
        setBusy(true)
        clearSteps()
        log("Restoring ${target.name}…")
        Thread {
            var report: BoostController.Report? = null
            BoostController.restore(this, target.packageName, done = { report = it })
            if (target.kind == GameKind.ROBLOX) {
                PrivilegedShell.executeBlocking("rm -f $FILE_TMP")
            }
            SessionSupervisor.end(this, null) {
                mainHandler.post {
                    setBusy(false)
                    renderSteps(report ?: BoostController.Report(target.packageName, emptyList(), 0L))
                    log("Restored game mode, DND, DNS and frozen apps for ${target.name}.")
                    renderCommandLog()
                    updateGameSpaceUi()
                }
            }
        }.apply { isDaemon = true }.start()
    }

    private fun showStatus() {
        val target = selectedTarget
        if (target.packageName.isBlank()) {
            log("Choose an installed game first.")
            return
        }
        setBusy(true)
        clearSteps()
        log("Reading status for ${target.name}…")
        Thread {
            val pkg = BoostController.shellQuote(target.packageName)
            val lines = mutableListOf<Pair<String, String>>()
            lines += "Transport" to (PrivilegedShell.transport().name.lowercase())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                lines += "Game modes" to PrivilegedShell.executeBlocking("cmd game list-modes $pkg").text
                lines += "Game configs" to PrivilegedShell.executeBlocking("cmd game list-configs $pkg").text
            }
            val layerDump = PrivilegedShell.executeBlocking("dumpsys SurfaceFlinger --list")
            val layers = SurfaceFlingerFpsMonitor.candidateLayers(layerDump.stdout, target.packageName)
            lines += "Layers" to (layers.take(3).joinToString("\n").ifBlank { "none matching this package" })
            lines += "Measured FPS" to (
                SurfaceFlingerFpsMonitor.read(target.packageName, layers.firstOrNull())?.let {
                    "${it.fps} (${it.source.name.lowercase()})"
                } ?: "no fresh data"
                )
            mainHandler.post {
                setBusy(false)
                lines.forEach { (label, value) -> addStepRow(BoostController.Step(label, value, null)) }
                log("Status read. Nothing was changed.")
                renderCommandLog()
            }
        }.apply { isDaemon = true }.start()
    }

    private fun setBusy(busy: Boolean) {
        btnApplyLaunch.isEnabled = !busy
        btnApply.isEnabled = !busy
        btnReset.isEnabled = !busy
        btnStatus.isEnabled = !busy
    }

    private fun writeRobloxPreset(target: GameTarget, plan: BoostPlan) {
        val preset = selectedPreset()
        val json = buildRobloxJson(plan.fps, preset)
        val result = PrivilegedShell.executeBlocking(
            "mkdir -p /data/local/tmp && printf '%s' '$json' > $FILE_TMP && chmod 644 $FILE_TMP"
        )
        CommandLog.shell(
            "ROBLOX",
            "ClientAppSettings.json • ${preset.name.lowercase()} preset",
            "printf '%s' '<flags>' > $FILE_TMP",
            result,
            target.packageName,
            this,
        )
        mainHandler.post {
            addStepRow(
                BoostController.Step(
                    "Roblox flags",
                    if (result.ok) "Wrote ClientAppSettings.json (${preset.name.lowercase()})."
                    else "Could not write Roblox flags.",
                    result.ok
                )
            )
        }
    }

    private fun launchTarget(target: GameTarget, plan: BoostPlan) {
        Thread {
            // Give the game a clean start so the Game Mode request is picked up.
            PrivilegedShell.executeBlocking("am force-stop ${BoostController.shellQuote(target.packageName)}")
            Thread.sleep(400)
            mainHandler.post {
                val intent = packageManager.getLaunchIntentForPackage(target.packageName)
                if (intent != null) {
                    startActivity(intent)
                    appendLog("Launched ${target.name}.")
                } else {
                    log("${target.name} has no launch activity; open it from the app drawer.")
                }
            }
        }.apply { isDaemon = true }.start()
    }

    // ── Command / step UI ────────────────────────────────────────────────────────

    private fun clearSteps() {
        (stepList as ViewGroup).removeAllViews()
    }

    private fun addStepRow(step: BoostController.Step) {
        val container = stepList as ViewGroup
        val row = LayoutInflater.from(this).inflate(R.layout.row_step, container, false)
        val dot = row.findViewById<View>(R.id.stepDot)
        dot.setBackgroundResource(
            when (step.ok) {
                true -> R.drawable.bg_dot_ok
                false -> R.drawable.bg_dot_fail
                null -> R.drawable.bg_dot_off
            }
        )
        row.findViewById<TextView>(R.id.stepLabel).text = step.label
        row.findViewById<TextView>(R.id.stepDetail).text = step.detail
        container.addView(row)
    }


    // ── ADB command deck ─────────────────────────────────────────────────────────

    /**
     * Builds the tappable command deck from [CommandDeck].
     *
     * Each button runs exactly one command through the privileged shell, on a background
     * thread, and writes the command plus its output to the console. Buttons that need a game
     * are disabled until one is selected, and root-only buttons stay disabled without root, so
     * a tap can never do something the device cannot do.
     */
    private fun buildCommandDeck() {
        val container = deckContainer as ViewGroup
        container.removeAllViews()
        val shizuku = PrivilegedShell.shizukuReady()
        val root = PrivilegedShell.rootReady()
        // bindActions runs before the installed-game list is read, so this can be reached with
        // no selection yet; an empty package simply disables the game-scoped rows.
        val pkg = if (::selectedTarget.isInitialized) selectedTarget.packageName else ""

        for (group in CommandDeck.groups()) {
            val header = TextView(this).apply {
                text = group.title
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.hud_muted))
                textSize = 10f
                letterSpacing = 0.12f
                setPadding(0, dp(12), 0, dp(6))
            }
            container.addView(header)

            for (action in CommandDeck.actionsFor(group)) {
                val row = LayoutInflater.from(this).inflate(R.layout.row_command_button, container, false)
                row.findViewById<TextView>(R.id.cmdTitle).text = action.title
                row.findViewById<TextView>(R.id.cmdDetail).text = action.detail
                val badge = row.findViewById<TextView>(R.id.cmdBadge)
                val dot = row.findViewById<View>(R.id.cmdDot)

                val needsGame = action.needsPackage && !CommandDeck.valid(pkg)
                val rootOnly = action.privilege == CommandDeck.Privilege.ROOT && !root
                val noShell = !shizuku && !root
                val enabled = !needsGame && !rootOnly && !noShell

                badge.text = when {
                    action.privilege == CommandDeck.Privilege.ROOT -> if (root) "ROOT" else "needs root"
                    needsGame -> "pick game"
                    noShell -> "needs shell"
                    else -> "adb"
                }
                dot.setBackgroundResource(
                    if (enabled) R.drawable.bg_dot_ok else R.drawable.bg_dot_off
                )
                row.isEnabled = enabled
                row.alpha = if (enabled) 1f else 0.55f
                row.setOnClickListener { if (enabled) runDeckAction(action) }
                container.addView(row)
            }
        }
    }

    private fun runDeckAction(action: CommandDeck.Action) {
        if (!::selectedTarget.isInitialized) return
        val pkg = selectedTarget.packageName
        val command = CommandDeck.resolve(action, pkg, panelHz = DeviceMetrics.panelHz(this))
        if (command == null) {
            log(
                if (action.usesPanelHz) "This display reports no rate above 60 Hz, so ${action.title} has nothing to set."
                else "Pick an installed game first — ${action.title} is game-scoped."
            )
            return
        }
        log("Running ${action.title}…")
        addStepRow(BoostController.Step(action.title, command, null))
        Thread {
            val preference = if (action.privilege == CommandDeck.Privilege.ROOT) {
                PrivilegedShell.Transport.ROOT
            } else {
                PrivilegedShell.Transport.SHIZUKU
            }
            val result = PrivilegedShell.executeBlocking(command, timeoutSec = 25, prefer = preference)
            CommandLog.shell(
                tag = action.group.name.take(6),
                message = action.title,
                command = command,
                result = result,
                packageName = pkg.takeIf { action.needsPackage },
                context = this,
            )
            mainHandler.post {
                addStepRow(
                    BoostController.Step(
                        action.title,
                        result.text.ifBlank {
                            if (result.ok) "Done, no output." else result.kind.name.lowercase().replace('_', ' ')
                        },
                        result.ok,
                    )
                )
                renderCommandLog()
                updateShellUi()
                if (action.id == "reenable_frozen") {
                    log("Re-enabled any frozen apps. Check the console for details.")
                }
            }
        }.apply { isDaemon = true }.start()
    }

    /** Hands the console to any app, so a bug report can include exactly what ran. */
    private fun shareConsole() {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "FPSMAXXING console")
            putExtra(Intent.EXTRA_TEXT, CommandLog.exportText())
        }
        try {
            startActivity(Intent.createChooser(intent, "Share console"))
        } catch (_: Throwable) {
            log("No app available to share the console.")
        }
    }

    private fun renderSteps(report: BoostController.Report) {
        clearSteps()
        report.steps.forEach { addStepRow(it) }
    }

    /**
     * Repaints the console from the structured log.
     *
     * The log is read from disk on a worker because it is a 250-entry ring, and the panel is
     * refreshed on a timer so a command finished by the HUD service shows up here too.
     */
    private fun renderCommandLog() {
        val size = CommandLog.read().size
        logView.text = CommandLog.render(limit = 40)
        consoleCount.text = "$size ${if (size == 1) "entry" else "entries"}"
    }

    /** Coalesces slider drags into one service notification after the user stops moving. */
    private val hudPreferencePush = Runnable { notifyServiceSelection() }

    private val consoleRefresh = object : Runnable {
        override fun run() {
            if (::logView.isInitialized) {
                renderCommandLog()
                updateShellUi()
            }
            mainHandler.postDelayed(this, 2_000L)
        }
    }

    private fun startConsoleRefresh() {
        mainHandler.removeCallbacks(consoleRefresh)
        mainHandler.post(consoleRefresh)
    }

    private fun stopConsoleRefresh() {
        mainHandler.removeCallbacks(consoleRefresh)
    }

    private fun showCommandLog() {
        MaterialAlertDialogBuilder(this)
            .setTitle("Command console · ${CommandLog.read().size} entries")
            .setMessage(CommandLog.exportText())
            .setPositiveButton("Close", null)
            .setNeutralButton("Share") { _, _ -> shareConsole() }
            .setNegativeButton("Clear") { _, _ ->
                CommandLog.clear()
                renderCommandLog()
            }
            .show()
    }

    // ── Roblox ───────────────────────────────────────────────────────────────────

    private fun selectedPreset(): Preset = when (presetToggle.checkedButtonId) {
        R.id.btnPresetBalanced -> Preset.BALANCED
        R.id.btnPresetKeep -> Preset.KEEP
        else -> Preset.LOW
    }

    private fun buildRobloxJson(fps: Int, preset: Preset): String {
        val sb = StringBuilder("{\"DFIntTaskSchedulerTargetFps\":").append(fps)
        when (preset) {
            Preset.KEEP -> Unit
            Preset.LOW -> {
                sb.append(",\"DFFlagTextureQualityOverrideEnabled\":true")
                sb.append(",\"DFIntTextureQualityOverride\":1")
                sb.append(",\"DFIntDebugFRMQualityLevelOverride\":1")
                sb.append(",\"FIntDebugForceMSAASamples\":1")
                sb.append(",\"FIntFRMMaxGrassDistance\":0")
            }
            Preset.BALANCED -> {
                sb.append(",\"DFFlagTextureQualityOverrideEnabled\":true")
                sb.append(",\"DFIntTextureQualityOverride\":2")
                sb.append(",\"DFIntDebugFRMQualityLevelOverride\":5")
                sb.append(",\"FIntDebugForceMSAASamples\":2")
                sb.append(",\"FIntFRMMaxGrassDistance\":200")
            }
        }
        return sb.append("}").toString()
    }

    // ── Games ────────────────────────────────────────────────────────────────────

    @Suppress("DEPRECATION")
    private fun findGameTargets(): List<GameTarget> {
        val targets = linkedMapOf<String, GameTarget>()
        for ((pkg, kind) in listOf(ROBLOX to GameKind.ROBLOX, MOBILE_LEGENDS to GameKind.MOBILE_LEGENDS)) {
            val info = try {
                packageManager.getApplicationInfo(pkg, 0)
            } catch (_: Throwable) {
                null
            } ?: continue
            if (isSystemApp(info)) continue
            targets[pkg] = GameTarget(
                name = info.loadLabel(packageManager)?.toString()?.trim().orEmpty().ifBlank { pkg },
                packageName = pkg,
                kind = kind,
                icon = try { info.loadIcon(packageManager) } catch (_: Throwable) { null }
            )
        }
        try {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            for (resolve in packageManager.queryIntentActivities(intent, 0)) {
                val info = resolve.activityInfo?.applicationInfo ?: continue
                val pkg = info.packageName ?: continue
                if (pkg == packageName || pkg in targets || isSystemApp(info)) continue
                if (info.category != ApplicationInfo.CATEGORY_GAME) continue
                val name = info.loadLabel(packageManager)?.toString()?.trim().orEmpty()
                if (name.isEmpty()) continue
                targets[pkg] = GameTarget(
                    name = name,
                    packageName = pkg,
                    kind = GameKind.OTHER,
                    icon = try { info.loadIcon(packageManager) } catch (_: Throwable) { null }
                )
            }
        } catch (_: Throwable) {
        }
        return targets.values.sortedBy { it.name.lowercase() }
    }

    private fun isSystemApp(info: ApplicationInfo): Boolean =
        info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0

    @Suppress("DEPRECATION")
    private fun isPackageInstalled(pkg: String): Boolean = if (pkg.isBlank()) false else try {
        packageManager.getPackageInfo(pkg, 0)
        true
    } catch (_: Throwable) {
        false
    }

    private fun chooseDefaultTarget(): GameTarget? =
        gameTargets.firstOrNull { it.kind == GameKind.ROBLOX }
            ?: gameTargets.firstOrNull { it.kind == GameKind.MOBILE_LEGENDS }
            ?: gameTargets.firstOrNull()

    private fun showGamePicker() {
        if (gameTargets.isEmpty()) {
            log("No user-installed games were found.")
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Choose a game")
            .setAdapter(GamePickerAdapter(gameTargets)) { dialog, which ->
                gameTargets.getOrNull(which)?.let { target ->
                    val changed = selectedTarget.packageName != target.packageName
                    selectedTarget = target
                    gameSpacePreferences.edit()
                        .putString(BoostPreferences.KEY_SELECTED_PACKAGE, target.packageName)
                        .apply()
                    if (changed) {
                        SessionSupervisor.end(this, null)
                        notifyServiceSelection()
                    }
                    loadSelectedPlanIntoUi()
                    updateSelectedGameUi()
                    updateGameSpaceUi()
                    validationNotice = null
                    log("Selected ${target.name}. Only ${target.packageName} receives commands.")
                }
                dialog.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private inner class GamePickerAdapter(private val items: List<GameTarget>) : BaseAdapter() {
        override fun getCount() = items.size
        override fun getItem(position: Int) = items[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = convertView ?: layoutInflater.inflate(R.layout.row_game_picker, parent, false)
            val target = getItem(position)
            row.findViewById<ImageView>(R.id.gameRowIcon).setImageDrawable(
                target.icon ?: getDrawable(android.R.drawable.sym_def_app_icon)
            )
            row.findViewById<TextView>(R.id.gameRowName).text = target.name
            row.findViewById<TextView>(R.id.gameRowPackage).text = target.packageName
            return row
        }
    }

    private fun updateSelectedGameUi() {
        val hasGame = selectedTarget.packageName.isNotBlank() && isPackageInstalled(selectedTarget.packageName)
        val isRoblox = hasGame && selectedTarget.kind == GameKind.ROBLOX
        val icon = selectedTarget.icon ?: getDrawable(android.R.drawable.sym_def_app_icon)
        selectedGameIcon.setImageDrawable(icon)
        selectedGameName.text = selectedTarget.name
        selectedGamePackage.text = if (hasGame) selectedTarget.packageName else "Install a game to get started"
        homeGameIcon.setImageDrawable(icon)
        homeGameName.text = selectedTarget.name
        homeGamePackage.text = if (hasGame) selectedTarget.packageName else "No game selected"
        btnHomeChooseGame.isEnabled = gameTargets.isNotEmpty()
        btnHomeBoost.isEnabled = hasGame
        btnChooseGame.isEnabled = gameTargets.isNotEmpty()
        performanceSettings.visibility = if (hasGame) View.VISIBLE else View.GONE
        robloxControls.visibility = if (isRoblox) View.VISIBLE else View.GONE
        btnApplyLaunch.isEnabled = hasGame
        btnApply.isEnabled = hasGame
        btnReset.isEnabled = hasGame
        btnStatus.isEnabled = hasGame
        btnApplyLaunch.text = if (isRoblox) "BOOST & LAUNCH ROBLOX" else "BOOST & LAUNCH GAME"
        btnReset.text = if (isRoblox) "Restore" else "Restore"
        gameGuideView.text = gameGuide(selectedTarget, hasGame)
        actionHintView.text = validationNotice
            ?: "Requests are best-effort. The game, display, hardware and thermals keep the final say."
        optionBackgroundAppsHint.text = BackgroundApps.describe(this, selectedTarget.packageName)
        val plan = BoostPlanStore.load(gamePreferences, selectedTarget.packageName)
        homeTargetFps.text = plan.fps.toString()
        homePanelHz.text = "panel ${DeviceMetrics.panelHz(this)} Hz"
        if (::deckContainer.isInitialized) buildCommandDeck()
    }

    private fun gameGuide(target: GameTarget, hasGame: Boolean): String = when {
        !hasGame -> "Install a game such as Roblox or Mobile Legends. System apps are excluded."
        target.kind == GameKind.ROBLOX ->
            "Roblox: also set Settings → Frame Rate inside the game. The FPS here is an Android Game Mode request; Roblox keeps its own cap."
        target.kind == GameKind.MOBILE_LEGENDS ->
            "Mobile Legends: pick the highest in-game Frame Rate. Android Game Mode only applies where the device supports it."
        else ->
            "${target.name}: configure its in-game FPS and graphics too. Android Game Mode support varies by device."
    }

    private fun updateDeviceInfo() {
        if (!::screenInfoView.isInitialized) return
        val pm = getSystemService(POWER_SERVICE) as? PowerManager
        val saver = if (pm?.isPowerSaveMode == true) "ON" else "off"
        val thermal = thermalSummary(pm)
        val installed = if (isPackageInstalled(selectedTarget.packageName)) "installed" else "not installed"
        val info = "$currentRefreshHz Hz now / $maxSupportedHz Hz max • saver $saver • thermal $thermal • ${selectedTarget.name} $installed"
        screenInfoView.text = info
        homeDeviceInfo.text = info
        settingsThermalInfo.text =
            "Thermal: $thermal • Battery saver: $saver. Android's thermal policy is never disabled."
    }

    private fun thermalSummary(pm: PowerManager?): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || pm == null) return "unknown"
        return try {
            when (pm.currentThermalStatus) {
                PowerManager.THERMAL_STATUS_NONE -> "normal"
                PowerManager.THERMAL_STATUS_LIGHT -> "warm"
                PowerManager.THERMAL_STATUS_MODERATE -> "hot"
                else -> "throttling"
            }
        } catch (_: Throwable) {
            "unknown"
        }
    }

    @Suppress("DEPRECATION")
    private fun updateDisplayRates() {
        try {
            val display = windowManager.defaultDisplay
            currentRefreshHz = display.refreshRate.roundToInt().coerceAtLeast(30)
            maxSupportedHz = display.supportedModes.maxOfOrNull { it.refreshRate.roundToInt() }
                ?.coerceAtLeast(currentRefreshHz) ?: currentRefreshHz
        } catch (_: Throwable) {
            currentRefreshHz = 60
            maxSupportedHz = 60
        }
    }

    @Suppress("DEPRECATION")
    private fun packageVersionName(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: "4.0"
    } catch (_: Throwable) {
        "4.0"
    }

    // ── HUD / Game Space ─────────────────────────────────────────────────────────

    private fun hasOverlayPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this)

    private fun hasUsageAccess(): Boolean = ForegroundApp.hasUsageAccess(this)

    private fun hasNotificationPermission(): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    private fun toggleHud(enable: Boolean) {
        if (!enable) {
            disableGameSpace()
            return
        }
        if (selectedTarget.packageName.isBlank() || !isPackageInstalled(selectedTarget.packageName)) {
            setHudSwitches(false)
            settingsGameSpaceStatus.text = "Choose an installed game before enabling the HUD."
            return
        }
        pendingGameSpaceEnable = true
        setHudSwitches(false)
        when {
            !hasOverlayPermission() -> {
                settingsGameSpaceStatus.text = "Allow display-over-apps, then return here."
                openOverlayPermissionSettings()
            }
            !hasUsageAccess() -> {
                settingsGameSpaceStatus.text = "Allow Usage Access so the HUD knows when your game is open."
                openUsagePermissionSettings()
            }
            !hasNotificationPermission() && Build.VERSION.SDK_INT >= 33 -> {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            else -> activateGameSpace()
        }
        updateGameSpaceUi()
    }

    private fun continuePendingGameSpaceSetup() {
        if (!pendingGameSpaceEnable) return
        when {
            !hasOverlayPermission() ->
                settingsGameSpaceStatus.text = "Waiting for display-over-apps permission."
            !hasUsageAccess() ->
                settingsGameSpaceStatus.text = "Waiting for Usage Access so game detection works."
            else -> activateGameSpace()
        }
        updateGameSpaceUi()
    }

    private fun activateGameSpace() {
        if (selectedTarget.packageName.isBlank() || !isPackageInstalled(selectedTarget.packageName)) {
            pendingGameSpaceEnable = false
            gameSpacePreferences.edit().putBoolean(BoostPreferences.KEY_ENABLED, false).apply()
            setHudSwitches(false)
            return
        }
        if (!hasOverlayPermission() || !hasUsageAccess()) {
            continuePendingGameSpaceSetup()
            return
        }
        pendingGameSpaceEnable = false
        gameSpacePreferences.edit()
            .putBoolean(BoostPreferences.KEY_ENABLED, true)
            .putBoolean(BoostPreferences.KEY_OVERLAY_VISIBLE, true)
            .apply()
        setHudSwitches(true)
        try {
            ContextCompat.startForegroundService(this, Intent(this, GameSpaceService::class.java))
            settingsGameSpaceStatus.text =
                "On. The bubble shows ${selectedTarget.name}'s measured FPS; commands stay scoped to it."
        } catch (t: Throwable) {
            gameSpacePreferences.edit().putBoolean(BoostPreferences.KEY_ENABLED, false).apply()
            setHudSwitches(false)
            settingsGameSpaceStatus.text = "Could not start the HUD: ${t.message ?: t.javaClass.simpleName}"
        }
        updateGameSpaceUi()
    }

    private fun disableGameSpace() {
        pendingGameSpaceEnable = false
        gameSpacePreferences.edit().putBoolean(BoostPreferences.KEY_ENABLED, false).apply()
        stopService(Intent(this, GameSpaceService::class.java))
        setHudSwitches(false)
        updateGameSpaceUi()
    }

    private fun startHudService() {
        if (!hasOverlayPermission() || !hasUsageAccess()) return
        val intent = Intent(this, GameSpaceService::class.java)
        try {
            ContextCompat.startForegroundService(this, intent)
        } catch (_: Throwable) {
            // Non-fatal: the HUD toggle in Settings reports the real state.
        }
    }

    private fun notifyServiceSelection() {
        if (!gameSpacePreferences.getBoolean(BoostPreferences.KEY_ENABLED, false)) return
        val intent = Intent(this, GameSpaceService::class.java).apply {
            action = GameSpaceService.ACTION_SYNC_SELECTION
        }
        try {
            ContextCompat.startForegroundService(this, intent)
        } catch (_: Throwable) {
        }
    }

    private fun setHudSwitches(checked: Boolean) {
        syncingUi = true
        switchGameSpace.isChecked = checked
        switchHudHome.isChecked = checked
        syncingUi = false
    }

    private fun updateGameSpaceUi() {
        if (!::settingsGameSpaceStatus.isInitialized) return
        val enabled = gameSpacePreferences.getBoolean(BoostPreferences.KEY_ENABLED, false)
        val overlay = hasOverlayPermission()
        val usage = hasUsageAccess()
        setHudSwitches(enabled)
        homeHudDot.setBackgroundResource(
            when {
                enabled && overlay && usage -> R.drawable.bg_dot_ok
                enabled -> R.drawable.bg_dot_warn
                else -> R.drawable.bg_dot_off
            }
        )
        homeGameSpaceStatus.text = when {
            enabled && overlay && usage -> "On • bubble shows ${selectedTarget.name} FPS"
            enabled -> "On, but a permission is missing"
            else -> "Off • floating bubble + live FPS"
        }
        btnHomeHud.text = if (enabled) "Hide floating HUD" else "Show floating FPS HUD"
        settingsGameSpaceStatus.text = when {
            pendingGameSpaceEnable && !overlay -> "Setup pending: allow display-over-apps."
            pendingGameSpaceEnable && !usage -> "Setup pending: allow Usage Access."
            pendingGameSpaceEnable -> "Setup pending: finish the permission prompt."
            enabled && overlay && usage -> "On. One bubble, one game: ${selectedTarget.name}."
            enabled -> "Saved as on, but a required permission is missing."
            else -> "Off. Enabling shows only ${selectedTarget.name}'s FPS."
        }
        btnOverlayPermission.text = if (overlay) "Display-over-apps: allowed" else "Allow display over games"
        btnUsagePermission.text = if (usage) "Game detection: allowed" else "Allow game detection (Usage Access)"
        btnNotificationPermission.visibility = if (Build.VERSION.SDK_INT >= 33) View.VISIBLE else View.GONE
        btnNotificationPermission.text =
            if (hasNotificationPermission()) "HUD notifications: allowed" else "Enable HUD notifications"
        updateShellUi()
    }

    private fun openOverlayPermissionSettings() {
        pendingGameSpaceEnable = true
        try {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        } catch (_: Exception) {
            settingsGameSpaceStatus.text = "Open Settings → Apps → Special access → Display over other apps."
        }
    }

    private fun openUsagePermissionSettings() {
        pendingGameSpaceEnable = true
        try {
            startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        } catch (_: Exception) {
            settingsGameSpaceStatus.text = "Open Settings → Special app access → Usage access."
        }
    }

    private fun requestOrOpenNotificationSettings() {
        if (Build.VERSION.SDK_INT >= 33 && !hasNotificationPermission()) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        try {
            startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra("android.provider.extra.APP_PACKAGE", packageName)
            )
        } catch (_: Exception) {
            settingsGameSpaceStatus.text = "Notifications are managed in Android app settings."
        }
    }

    private fun openBatterySettings() {
        try {
            startActivity(Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS))
        } catch (_: Exception) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }

    // ── Small helpers ────────────────────────────────────────────────────────────

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun log(message: String) {
        runOnUiThread { logView.text = message }
    }

    private fun appendLog(message: String) {
        runOnUiThread {
            val previous = logView.text.toString()
            logView.text = if (previous.isBlank() || previous == "Ready.") message else previous + "\n" + message
        }
    }

    private fun toastLog(message: String) {
        runOnUiThread { log(message) }
    }
}
