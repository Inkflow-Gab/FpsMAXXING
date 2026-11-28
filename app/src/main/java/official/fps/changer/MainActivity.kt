package official.fps.changer

import android.Manifest
import android.app.AppOpsManager
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.ArrayAdapter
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
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import rikka.shizuku.Shizuku
import kotlin.math.abs
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    private enum class Preset { MAX, BALANCED, KEEP }
    private enum class GameKind { ROBLOX, MOBILE_LEGENDS, OTHER }

    private data class GameTarget(
        val name: String,
        val packageName: String,
        val kind: GameKind,
        val icon: Drawable?
    )

    private data class ScaleOption(val label: String, val commandValue: String)

    private companion object {
        const val FILE_TMP = "/data/local/tmp/ClientAppSettings.json"
        const val DIR_PRIVATE = "/data/data/com.roblox.client/files/exe/ClientSettings"
        const val FILE_PRIVATE = "$DIR_PRIVATE/ClientAppSettings.json"
        const val ROBLOX = "com.roblox.client"
        const val MOBILE_LEGENDS = "com.mobile.legends"
        val FPS_VALUES = listOf(30, 60, 90, 120, 144, 165, 180, 200, 240)
        val SCALE_OPTIONS = listOf(
            ScaleOption("Original resolution (100%)", "disable"),
            ScaleOption("Slightly lower (90%)", "0.9"),
            ScaleOption("Lower (80%)", "0.8"),
            ScaleOption("Lowest (70%)", "0.7")
        )
    }

    private lateinit var presetToggle: MaterialButtonToggleGroup
    private lateinit var bottomNavigation: BottomNavigationView
    private lateinit var screenHome: View
    private lateinit var screenBooster: View
    private lateinit var screenSettings: View
    private lateinit var screenAbout: View
    private lateinit var homeGameIcon: ImageView
    private lateinit var homeGameName: TextView
    private lateinit var homeGamePackage: TextView
    private lateinit var homeDeviceInfo: TextView
    private lateinit var homeGameSpaceStatus: TextView
    private lateinit var btnHomeBoost: MaterialButton
    private lateinit var btnHomeChooseGame: MaterialButton
    private lateinit var btnHomeGameSpace: MaterialButton
    private lateinit var btnHomeOpenBooster: MaterialButton
    private lateinit var switchGameSpace: MaterialSwitch
    private lateinit var switchAutoBoost: MaterialSwitch
    private lateinit var switchPerformancePriority: MaterialSwitch
    private lateinit var settingsGameSpaceStatus: TextView
    private lateinit var settingsThermalInfo: TextView
    private lateinit var settingsVersion: TextView
    private lateinit var btnOverlayPermission: MaterialButton
    private lateinit var btnUsagePermission: MaterialButton
    private lateinit var btnNotificationPermission: MaterialButton
    private lateinit var btnBatterySettings: MaterialButton
    private lateinit var btnChooseGame: MaterialButton
    private lateinit var selectedGameIcon: ImageView
    private lateinit var selectedGameName: TextView
    private lateinit var selectedGamePackage: TextView
    private lateinit var fpsDropdown: MaterialAutoCompleteTextView
    private lateinit var scaleDropdown: MaterialAutoCompleteTextView
    private lateinit var logView: TextView
    private lateinit var screenInfoView: TextView
    private lateinit var gameGuideView: TextView
    private lateinit var actionHintView: TextView
    private lateinit var performanceSettings: View
    private lateinit var robloxControls: View
    private lateinit var btnApplyLaunch: MaterialButton
    private lateinit var btnApply: MaterialButton
    private lateinit var btnReset: MaterialButton
    private lateinit var btnStatus: MaterialButton

    private var gameTargets: List<GameTarget> = emptyList()
    private lateinit var selectedTarget: GameTarget
    private var currentRefreshHz = 60
    private var maxSupportedHz = 60
    private var fpsChoices = FPS_VALUES
    private var activeScreen: View? = null
    private var pendingGameSpaceEnable = false
    private var updatingGameSpaceSwitch = false
    private var notificationRequestInFlight = false

    private val gamePreferences by lazy {
        getSharedPreferences(BoostPreferences.PER_GAME_STORE, MODE_PRIVATE)
    }
    private val gameSpacePreferences by lazy {
        getSharedPreferences(BoostPreferences.GAME_SPACE_STORE, MODE_PRIVATE)
    }
    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        notificationRequestInFlight = false
        if (pendingGameSpaceEnable) {
            if (!granted) {
                settingsGameSpaceStatus.text = "Notification permission was declined. Game Space can still run; Android may show its notice in system controls."
            }
            activateGameSpace()
        } else {
            updateGameSpaceUi()
        }
    }

    private val permListener = Shizuku.OnRequestPermissionResultListener { _, result ->
        log(
            if (result == PackageManager.PERMISSION_GRANTED) {
                "Shizuku permission granted. Tap the action again."
            } else {
                "Shizuku permission denied."
            }
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val root = findViewById<View>(R.id.root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        bottomNavigation = findViewById(R.id.bottomNavigation)
        screenHome = findViewById(R.id.screenHome)
        screenBooster = findViewById(R.id.screenBooster)
        screenSettings = findViewById(R.id.screenSettings)
        screenAbout = findViewById(R.id.screenAbout)
        homeGameIcon = findViewById(R.id.homeGameIcon)
        homeGameName = findViewById(R.id.homeGameName)
        homeGamePackage = findViewById(R.id.homeGamePackage)
        homeDeviceInfo = findViewById(R.id.homeDeviceInfo)
        homeGameSpaceStatus = findViewById(R.id.homeGameSpaceStatus)
        btnHomeBoost = findViewById(R.id.btnHomeBoost)
        btnHomeChooseGame = findViewById(R.id.btnHomeChooseGame)
        btnHomeGameSpace = findViewById(R.id.btnHomeGameSpace)
        btnHomeOpenBooster = findViewById(R.id.btnHomeOpenBooster)
        presetToggle = findViewById(R.id.presetToggle)
        btnChooseGame = findViewById(R.id.btnChooseGame)
        selectedGameIcon = findViewById(R.id.selectedGameIcon)
        selectedGameName = findViewById(R.id.selectedGameName)
        selectedGamePackage = findViewById(R.id.selectedGamePackage)
        fpsDropdown = findViewById(R.id.fpsDropdown)
        scaleDropdown = findViewById(R.id.scaleDropdown)
        logView = findViewById(R.id.logView)
        screenInfoView = findViewById(R.id.screenInfoView)
        gameGuideView = findViewById(R.id.gameGuideView)
        actionHintView = findViewById(R.id.actionHintView)
        performanceSettings = findViewById(R.id.performanceSettings)
        robloxControls = findViewById(R.id.robloxControls)
        btnApplyLaunch = findViewById(R.id.btnApplyLaunch)
        btnApply = findViewById(R.id.btnApply)
        btnReset = findViewById(R.id.btnReset)
        btnStatus = findViewById(R.id.btnStatus)
        switchGameSpace = findViewById(R.id.switchGameSpace)
        switchAutoBoost = findViewById(R.id.switchAutoBoost)
        switchPerformancePriority = findViewById(R.id.switchPerformancePriority)
        settingsGameSpaceStatus = findViewById(R.id.settingsGameSpaceStatus)
        settingsThermalInfo = findViewById(R.id.settingsThermalInfo)
        settingsVersion = findViewById(R.id.settingsVersion)
        btnOverlayPermission = findViewById(R.id.btnOverlayPermission)
        btnUsagePermission = findViewById(R.id.btnUsagePermission)
        btnNotificationPermission = findViewById(R.id.btnNotificationPermission)
        btnBatterySettings = findViewById(R.id.btnBatterySettings)

        updateDisplayRates()
        gameTargets = findGameTargets()
        val savedPackage = gameSpacePreferences.getString(BoostPreferences.KEY_SELECTED_PACKAGE, null)
        selectedTarget = gameTargets.firstOrNull { it.packageName == savedPackage }
            ?: chooseDefaultTarget()
            ?: GameTarget(
                name = "No installed games found",
                packageName = "",
                kind = GameKind.OTHER,
                icon = null
            )
        gameSpacePreferences.edit()
            .putString(BoostPreferences.KEY_SELECTED_PACKAGE, selectedTarget.packageName)
            .apply()
        activeScreen = screenHome
        updateSelectedGameUi()

        switchGameSpace.isChecked = gameSpacePreferences.getBoolean(BoostPreferences.KEY_ENABLED, false)
        switchAutoBoost.isChecked = gameSpacePreferences.getBoolean(BoostPreferences.KEY_AUTO_BOOST, true)
        switchPerformancePriority.isChecked = gameSpacePreferences.getBoolean(
            BoostPreferences.KEY_PERFORMANCE_PRIORITY,
            true
        )
        settingsVersion.text = "Game FPS Booster v${packageVersionName()} • Shizuku ADB shell"
        updateGameSpaceUi()

        bottomNavigation.setOnItemSelectedListener { item ->
            val screen = when (item.itemId) {
                R.id.navHome -> screenHome
                R.id.navBooster -> screenBooster
                R.id.navSettings -> screenSettings
                R.id.navAbout -> screenAbout
                else -> screenHome
            }
            navigateTo(screen)
            true
        }
        bottomNavigation.selectedItemId = R.id.navHome

        btnHomeBoost.setOnClickListener { applySelectedGame(launchAfter = true) }
        btnHomeChooseGame.setOnClickListener { showGamePicker() }
        btnHomeGameSpace.setOnClickListener { bottomNavigation.selectedItemId = R.id.navSettings }
        btnHomeOpenBooster.setOnClickListener { bottomNavigation.selectedItemId = R.id.navBooster }
        btnChooseGame.setOnClickListener { showGamePicker() }
        fpsDropdown.setOnItemClickListener { _, _, _, _ -> saveSelectedSettings() }
        scaleDropdown.setOnItemClickListener { _, _, _, _ -> saveSelectedSettings() }

        findViewById<View>(R.id.btnUseScreenHz).setOnClickListener {
            val fps = fpsChoices.minByOrNull { abs(it - currentRefreshHz) } ?: fpsChoices.last()
            fpsDropdown.setText("$fps FPS", false)
            saveSelectedSettings()
            log("Selected $fps FPS, closest to the display's current ${currentRefreshHz} Hz rate.")
        }
        findViewById<View>(R.id.btnDisplaySettings).setOnClickListener { openDisplaySettings() }
        btnBatterySettings.setOnClickListener { openBatterySettings() }

        switchGameSpace.setOnCheckedChangeListener { _, checked ->
            if (updatingGameSpaceSwitch) return@setOnCheckedChangeListener
            if (checked) beginGameSpaceEnable() else disableGameSpace()
        }
        switchAutoBoost.setOnCheckedChangeListener { _, checked ->
            gameSpacePreferences.edit().putBoolean(BoostPreferences.KEY_AUTO_BOOST, checked).apply()
            updateGameSpaceUi()
        }
        switchPerformancePriority.setOnCheckedChangeListener { _, checked ->
            gameSpacePreferences.edit().putBoolean(BoostPreferences.KEY_PERFORMANCE_PRIORITY, checked).apply()
            updateGameSpaceUi()
            requestGameSpaceReapply()
        }
        btnOverlayPermission.setOnClickListener { openOverlayPermissionSettings() }
        btnUsagePermission.setOnClickListener { openUsagePermissionSettings() }
        btnNotificationPermission.setOnClickListener { requestOrOpenNotificationSettings() }

        Shizuku.addRequestPermissionResultListener(permListener)
        btnApplyLaunch.setOnClickListener { applySelectedGame(launchAfter = true) }
        btnApply.setOnClickListener { applySelectedGame(launchAfter = false) }
        btnReset.setOnClickListener { resetSelectedGame() }
        btnStatus.setOnClickListener { showStatus() }

        if (gameTargets.isEmpty()) {
            log("No installed games found. Install a game, then reopen Game FPS Booster.")
        } else {
            log("Ready • ${selectedTarget.name} selected. Choose a saved FPS request or enable Game Space.")
        }
    }

    override fun onResume() {
        super.onResume()
        if (::screenInfoView.isInitialized) {
            val previousFps = fpsDropdown.text.toString().filter { it.isDigit() }.toIntOrNull()
            updateDisplayRates()
            updateFpsChoices(previousFps)
            updateDeviceInfo()
            updateGameSpaceUi()
            if (pendingGameSpaceEnable) {
                continuePendingGameSpaceSetup()
            } else if (gameSpacePreferences.getBoolean(BoostPreferences.KEY_ENABLED, false) &&
                hasOverlayPermission() && hasUsageAccess()
            ) {
                startGameSpaceService()
            }
        }
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(permListener)
        super.onDestroy()
    }

    private fun navigateTo(target: View) {
        val previous = activeScreen
        if (previous === target) return
        activeScreen = target
        target.animate().cancel()
        target.visibility = View.VISIBLE
        target.alpha = 0f
        target.translationY = dp(10).toFloat()
        target.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(220L)
            .setInterpolator(AccelerateDecelerateInterpolator())
            .start()
        if (previous != null) {
            previous.animate().cancel()
            previous.animate()
                .alpha(0f)
                .translationY(-dp(6).toFloat())
                .setDuration(150L)
                .withEndAction {
                    previous.visibility = View.GONE
                    previous.alpha = 1f
                    previous.translationY = 0f
                }
                .start()
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun openDisplaySettings() {
        try {
            startActivity(Intent(Settings.ACTION_DISPLAY_SETTINGS))
        } catch (_: Exception) {
            log("Open phone Settings > Display to choose an available refresh rate.")
        }
    }

    private fun openBatterySettings() {
        try {
            startActivity(Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS))
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            } catch (_: Exception) {
                log("Open Android Settings > Battery to manage Battery Saver.")
            }
        }
    }

    private fun hasOverlayPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this)

    private fun hasUsageAccess(): Boolean = try {
        val appOps = getSystemService(APP_OPS_SERVICE) as AppOpsManager
        appOps.checkOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            packageName
        ) == AppOpsManager.MODE_ALLOWED
    } catch (_: Throwable) {
        false
    }

    private fun hasNotificationPermission(): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    private fun beginGameSpaceEnable() {
        if (selectedTarget.packageName.isBlank() || !isPackageInstalled(selectedTarget.packageName)) {
            setGameSpaceSwitch(false)
            settingsGameSpaceStatus.text = "Choose an installed game before enabling Game Space."
            return
        }
        pendingGameSpaceEnable = true
        setGameSpaceSwitch(false)
        when {
            !hasOverlayPermission() -> {
                settingsGameSpaceStatus.text = "Allow display-over-apps access, then return here."
                openOverlayPermissionSettings()
            }
            !hasUsageAccess() -> {
                settingsGameSpaceStatus.text = "Allow Usage Access so Game Space can identify foreground games."
                openUsagePermissionSettings()
            }
            else -> requestNotificationOrActivate()
        }
        updateGameSpaceUi()
    }

    private fun continuePendingGameSpaceSetup() {
        if (!pendingGameSpaceEnable) return
        when {
            !hasOverlayPermission() -> settingsGameSpaceStatus.text =
                "Setup is waiting for display-over-apps permission. Use the button below to grant it."
            !hasUsageAccess() -> settingsGameSpaceStatus.text =
                "Setup is waiting for Usage Access. Grant it below so game detection can work."
            else -> requestNotificationOrActivate()
        }
        updateGameSpaceUi()
    }

    private fun requestNotificationOrActivate() {
        if (Build.VERSION.SDK_INT >= 33 && !hasNotificationPermission()) {
            if (notificationRequestInFlight) return
            notificationRequestInFlight = true
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            activateGameSpace()
        }
    }

    private fun activateGameSpace() {
        if (selectedTarget.packageName.isBlank() || !isPackageInstalled(selectedTarget.packageName)) {
            pendingGameSpaceEnable = false
            gameSpacePreferences.edit().putBoolean(BoostPreferences.KEY_ENABLED, false).apply()
            setGameSpaceSwitch(false)
            settingsGameSpaceStatus.text = "Choose an installed game before enabling Game Space."
            updateGameSpaceUi()
            return
        }
        if (!hasOverlayPermission() || !hasUsageAccess()) {
            continuePendingGameSpaceSetup()
            return
        }
        pendingGameSpaceEnable = false
        gameSpacePreferences.edit().putBoolean(BoostPreferences.KEY_ENABLED, true).apply()
        setGameSpaceSwitch(true)
        try {
            ContextCompat.startForegroundService(this, Intent(this, GameSpaceService::class.java))
            settingsGameSpaceStatus.text = "On • watching only ${selectedTarget.name}. A persistent notification keeps Android's foreground service visible."
        } catch (error: Throwable) {
            gameSpacePreferences.edit().putBoolean(BoostPreferences.KEY_ENABLED, false).apply()
            setGameSpaceSwitch(false)
            settingsGameSpaceStatus.text = "Could not start Game Space: ${error.message ?: error.javaClass.simpleName}"
        }
        updateGameSpaceUi()
    }

    private fun disableGameSpace() {
        pendingGameSpaceEnable = false
        gameSpacePreferences.edit().putBoolean(BoostPreferences.KEY_ENABLED, false).apply()
        stopService(Intent(this, GameSpaceService::class.java))
        updateGameSpaceUi()
    }

    private fun startGameSpaceService(action: String? = null) {
        if (!hasOverlayPermission() || !hasUsageAccess()) return
        val intent = Intent(this, GameSpaceService::class.java).apply {
            if (action != null) this.action = action
        }
        try {
            ContextCompat.startForegroundService(this, intent)
        } catch (error: Throwable) {
            settingsGameSpaceStatus.text = "Could not start Game Space: ${error.message ?: error.javaClass.simpleName}"
        }
    }

    private fun requestGameSpaceReapply() {
        if (!gameSpacePreferences.getBoolean(BoostPreferences.KEY_ENABLED, false)) return
        startGameSpaceService(GameSpaceService.ACTION_REAPPLY)
    }

    private fun requestGameSpaceSelectionSync() {
        if (!gameSpacePreferences.getBoolean(BoostPreferences.KEY_ENABLED, false)) return
        startGameSpaceService(GameSpaceService.ACTION_SYNC_SELECTION)
    }

    private fun setGameSpaceSwitch(checked: Boolean) {
        updatingGameSpaceSwitch = true
        switchGameSpace.isChecked = checked
        updatingGameSpaceSwitch = false
    }

    private fun updateGameSpaceUi() {
        if (!::settingsGameSpaceStatus.isInitialized) return
        val enabled = gameSpacePreferences.getBoolean(BoostPreferences.KEY_ENABLED, false)
        val overlayGranted = hasOverlayPermission()
        val usageGranted = hasUsageAccess()
        setGameSpaceSwitch(enabled)
        btnOverlayPermission.text = if (overlayGranted) "Display-over-apps access allowed" else "Allow display over games"
        btnUsagePermission.text = if (usageGranted) "Game detection access allowed" else "Allow game detection (Usage Access)"
        btnNotificationPermission.visibility = if (Build.VERSION.SDK_INT >= 33) View.VISIBLE else View.GONE
        btnNotificationPermission.text = if (hasNotificationPermission()) {
            "Service notifications allowed"
        } else {
            "Enable service notifications"
        }
        val selectedLabel = selectedTarget.name.takeIf { selectedTarget.packageName.isNotBlank() } ?: "no game selected"
        val status = when {
            pendingGameSpaceEnable && !overlayGranted -> "Setup pending • allow display-over-apps access below."
            pendingGameSpaceEnable && !usageGranted -> "Setup pending • allow Usage Access below."
            pendingGameSpaceEnable -> "Setup pending • finish the permission prompt."
            enabled && overlayGranted && usageGranted -> "On • floating FPS controls monitor only $selectedLabel."
            enabled -> "Saved as on, but a required permission is currently missing."
            else -> "Off • enable this to monitor only $selectedLabel and show its floating FPS controls."
        }
        settingsGameSpaceStatus.text = status
        homeGameSpaceStatus.text = if (enabled && overlayGranted && usageGranted) {
            "Game Space is on • watching $selectedLabel only"
        } else {
            "Game Space is off • optional overlay permissions required"
        }
        btnHomeGameSpace.text = if (enabled) "Manage Game Space" else "Set up Game Space"
        switchAutoBoost.isChecked = gameSpacePreferences.getBoolean(BoostPreferences.KEY_AUTO_BOOST, true)
        switchPerformancePriority.isChecked = gameSpacePreferences.getBoolean(
            BoostPreferences.KEY_PERFORMANCE_PRIORITY,
            true
        )
        settingsVersion.text = "Game FPS Booster v${packageVersionName()} • Shizuku ADB shell"
    }

    private fun openOverlayPermissionSettings() {
        pendingGameSpaceEnable = true
        try {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
            )
        } catch (_: Exception) {
            settingsGameSpaceStatus.text = "Open Android Settings > Apps > Special app access > Display over other apps."
        }
    }

    private fun openUsagePermissionSettings() {
        pendingGameSpaceEnable = true
        try {
            startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        } catch (_: Exception) {
            settingsGameSpaceStatus.text = "Open Android Settings > Security & privacy > Usage access, then allow Game FPS Booster."
        }
    }

    private fun requestOrOpenNotificationSettings() {
        if (Build.VERSION.SDK_INT >= 33 && !hasNotificationPermission()) {
            if (notificationRequestInFlight) return
            notificationRequestInFlight = true
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            try {
                startActivity(
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra("android.provider.extra.APP_PACKAGE", packageName)
                )
            } catch (_: Exception) {
                settingsGameSpaceStatus.text = "Notification permission is managed in Android app settings."
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun packageVersionName(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: "3.2"
    } catch (_: Throwable) {
        "3.2"
    }

    @Suppress("DEPRECATION")
    private fun updateDisplayRates() {
        try {
            val display = windowManager.defaultDisplay
            currentRefreshHz = display.refreshRate.roundToInt().coerceAtLeast(30)
            maxSupportedHz = display.supportedModes
                .maxOfOrNull { it.refreshRate.roundToInt() }
                ?.coerceAtLeast(currentRefreshHz)
                ?: currentRefreshHz
        } catch (_: Throwable) {
            currentRefreshHz = 60
            maxSupportedHz = 60
        }
    }

    private fun updateFpsChoices(preserve: Int? = null) {
        // Offer targets through 240 FPS even when this display is slower; Android/game support decides what applies.
        fpsChoices = FPS_VALUES
        fpsDropdown.setAdapter(
            ArrayAdapter(
                this,
                android.R.layout.simple_dropdown_item_1line,
                fpsChoices.map { "$it FPS" }
            )
        )
        val saved = selectedTarget.packageName.takeIf { it.isNotBlank() }
            ?.let { gamePreferences.getInt(fpsPreferenceKey(it), -1) }
            ?.takeIf { it in fpsChoices }
        val chosen = preserve?.takeIf { it in fpsChoices }
            ?: saved
            ?: fpsChoices.minByOrNull { abs(it - currentRefreshHz) }
            ?: fpsChoices.last()
        fpsDropdown.setText("$chosen FPS", false)
    }

    private fun updateScaleOptions() {
        scaleDropdown.setAdapter(
            ArrayAdapter(
                this,
                android.R.layout.simple_dropdown_item_1line,
                SCALE_OPTIONS.map { it.label }
            )
        )
        val saved = selectedTarget.packageName.takeIf { it.isNotBlank() }
            ?.let { gamePreferences.getString(scalePreferenceKey(it), "disable") }
        val chosen = SCALE_OPTIONS.firstOrNull { it.commandValue == saved } ?: SCALE_OPTIONS.first()
        scaleDropdown.setText(chosen.label, false)
    }

    @Suppress("DEPRECATION")
    private fun findGameTargets(): List<GameTarget> {
        val targets = linkedMapOf<String, GameTarget>()
        val knownGames = listOf(
            ROBLOX to GameKind.ROBLOX,
            MOBILE_LEGENDS to GameKind.MOBILE_LEGENDS
        )

        // Keep known game profiles visible if installed, even if their manifest
        // does not declare CATEGORY_GAME.
        for ((pkg, kind) in knownGames) {
            val appInfo = try {
                packageManager.getApplicationInfo(pkg, 0)
            } catch (_: Throwable) {
                null
            } ?: continue
            if (isSystemApp(appInfo)) continue
            targets[pkg] = GameTarget(
                name = appInfo.loadLabel(packageManager)?.toString()?.trim().orEmpty().ifBlank { pkg },
                packageName = pkg,
                kind = kind,
                icon = try { appInfo.loadIcon(packageManager) } catch (_: Throwable) { null }
            )
        }

        // Discover installed, user-visible launcher apps whose Android app
        // category is GAME. Ordinary user apps and all system apps are excluded.
        try {
            val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            for (resolveInfo in packageManager.queryIntentActivities(launcherIntent, 0)) {
                val appInfo = resolveInfo.activityInfo?.applicationInfo ?: continue
                val pkg = appInfo.packageName ?: continue
                if (pkg == packageName || pkg in targets || isSystemApp(appInfo)) continue
                if (appInfo.category != ApplicationInfo.CATEGORY_GAME) continue
                val name = appInfo.loadLabel(packageManager)?.toString()?.trim().orEmpty()
                if (name.isEmpty()) continue
                targets[pkg] = GameTarget(
                    name = name,
                    packageName = pkg,
                    kind = GameKind.OTHER,
                    icon = try { appInfo.loadIcon(packageManager) } catch (_: Throwable) { null }
                )
            }
        } catch (_: Throwable) {
            // The known profiles above still work if package visibility is restricted.
        }

        return targets.values.sortedBy { it.name.lowercase() }
    }

    private fun isSystemApp(appInfo: ApplicationInfo): Boolean =
        appInfo.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0

    @Suppress("DEPRECATION")
    private fun isPackageInstalled(pkg: String): Boolean = if (pkg.isBlank()) {
        false
    } else try {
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
            log("No installed games were found. Only user-installed game apps are listed.")
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Choose an installed game")
            .setAdapter(GamePickerAdapter(gameTargets)) { dialog, which ->
                gameTargets.getOrNull(which)?.let { target ->
                    val selectionChanged = selectedTarget.packageName != target.packageName
                    selectedTarget = target
                    gameSpacePreferences.edit()
                        .putString(BoostPreferences.KEY_SELECTED_PACKAGE, target.packageName)
                        .apply()
                    updateSelectedGameUi()
                    updateGameSpaceUi()
                    if (selectionChanged) requestGameSpaceSelectionSync()
                    log("Selected ${target.name}\nPackage: ${target.packageName}\nOnly this game receives boost commands.")
                }
                dialog.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private inner class GamePickerAdapter(private val items: List<GameTarget>) : BaseAdapter() {
        override fun getCount(): Int = items.size
        override fun getItem(position: Int): GameTarget = items[position]
        override fun getItemId(position: Int): Long = position.toLong()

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

        val gameIcon = selectedTarget.icon ?: getDrawable(android.R.drawable.sym_def_app_icon)
        selectedGameIcon.setImageDrawable(gameIcon)
        selectedGameName.text = selectedTarget.name
        selectedGamePackage.text = if (hasGame) selectedTarget.packageName else "Install a game to get started"
        homeGameIcon.setImageDrawable(gameIcon)
        homeGameName.text = selectedTarget.name
        homeGamePackage.text = if (hasGame) selectedTarget.packageName else "Install a game to get started"
        btnHomeChooseGame.isEnabled = gameTargets.isNotEmpty()
        btnHomeBoost.isEnabled = hasGame
        btnChooseGame.text = if (gameTargets.isEmpty()) "No games found" else "Choose game"
        btnChooseGame.isEnabled = gameTargets.isNotEmpty()

        performanceSettings.visibility = if (hasGame) View.VISIBLE else View.GONE
        robloxControls.visibility = if (isRoblox) View.VISIBLE else View.GONE
        btnApplyLaunch.isEnabled = hasGame
        btnApply.isEnabled = hasGame
        btnReset.isEnabled = hasGame
        btnStatus.isEnabled = hasGame
        btnReset.text = if (isRoblox) "Reset / Remove" else "Reset game mode"
        btnApplyLaunch.text = if (isRoblox) "Boost & Launch Roblox" else "Boost & Launch Game"
        btnApply.text = if (isRoblox) "Apply without restart" else "Apply request only"
        actionHintView.text =
            "Requests are best-effort. 240 FPS is a target, not a promise; game, display, hardware, and thermal limits remain in control."
        gameGuideView.text = if (hasGame) gameGuide(selectedTarget) else {
            "Install a game such as Roblox or Mobile Legends. The picker excludes system apps and ordinary apps."
        }

        updateFpsChoices()
        updateScaleOptions()
        updateDeviceInfo()
    }

    private fun gameGuide(target: GameTarget): String = when (target.kind) {
        GameKind.ROBLOX ->
            "Roblox: set the real frame-rate cap in its menu > Settings > Frame Rate. The FPS / resolution options here use Android Game Mode when supported; local Roblox flags remain best-effort."
        GameKind.MOBILE_LEGENDS ->
            "Mobile Legends: also set the highest in-game Frame Rate option. Android Game Mode may apply the selected FPS or resolution scale if this device supports it. Lower in-game graphics if it still stutters."
        GameKind.OTHER ->
            "${target.name}: configure its own FPS/Graphics settings too. Android Game Mode may apply the selected FPS or resolution scale if the game and device support it."
    }

    private fun updateDeviceInfo() {
        if (!::screenInfoView.isInitialized) return
        val installed = if (isPackageInstalled(selectedTarget.packageName)) "installed" else "not installed"
        val powerManager = getSystemService(POWER_SERVICE) as? PowerManager
        val saver = if (powerManager?.isPowerSaveMode == true) "ON" else "off"
        val thermal = thermalSummary(powerManager)
        val info =
            "Display: $currentRefreshHz Hz now / $maxSupportedHz Hz max • Battery saver: $saver • Thermal: $thermal\n" +
                "${selectedTarget.name}: $installed"
        screenInfoView.text = info
        homeDeviceInfo.text = info
        settingsThermalInfo.text =
            "Thermal status: $thermal • Battery Saver: $saver. Android retains full thermal protections; this app never bypasses or disables them."
    }

    private fun thermalSummary(powerManager: PowerManager?): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || powerManager == null) return "unknown"
        return try {
            when (powerManager.currentThermalStatus) {
                PowerManager.THERMAL_STATUS_NONE -> "normal"
                PowerManager.THERMAL_STATUS_LIGHT -> "warm"
                PowerManager.THERMAL_STATUS_MODERATE -> "hot"
                PowerManager.THERMAL_STATUS_SEVERE,
                PowerManager.THERMAL_STATUS_CRITICAL,
                PowerManager.THERMAL_STATUS_EMERGENCY,
                PowerManager.THERMAL_STATUS_SHUTDOWN -> "very hot"
                else -> "unknown"
            }
        } catch (_: Throwable) {
            "unknown"
        }
    }

    private fun fpsPreferenceKey(pkg: String) = "fps:$pkg"
    private fun scalePreferenceKey(pkg: String) = "scale:$pkg"

    private fun selectedFps(): Int {
        val parsed = fpsDropdown.text.toString().filter { it.isDigit() }.toIntOrNull()
        return parsed?.takeIf { it in fpsChoices } ?: fpsChoices.last()
    }

    private fun selectedDownscale(): String {
        val label = scaleDropdown.text.toString()
        return SCALE_OPTIONS.firstOrNull { it.label == label }?.commandValue ?: "disable"
    }

    private fun saveSelectedSettings() {
        val pkg = selectedTarget.packageName
        if (pkg.isBlank()) return
        gamePreferences.edit()
            .putInt(fpsPreferenceKey(pkg), selectedFps())
            .putString(scalePreferenceKey(pkg), selectedDownscale())
            .apply()
        requestGameSpaceReapply()
    }

    private fun currentMode(): Mode = Mode.SHIZUKU

    private fun selectedPreset(): Preset = when (presetToggle.checkedButtonId) {
        R.id.btnPresetBalanced -> Preset.BALANCED
        R.id.btnPresetKeep -> Preset.KEEP
        else -> Preset.MAX
    }

    private fun ready(mode: Mode): Boolean {
        if (mode == Mode.ROOT) return true
        if (!Shizuku.pingBinder()) {
            log("Shizuku is not running. Start its service, then try again.")
            return false
        }
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            Shizuku.requestPermission(1)
            log("Requesting Shizuku permission. Grant it, then tap the action again.")
            return false
        }
        return true
    }

    private fun configureAndroidGameMode(
        target: GameTarget,
        mode: Mode,
        fps: Int,
        downscale: String
    ): ShResult? = GameModeController.apply(
        target.packageName,
        mode,
        fps,
        downscale,
        gameSpacePreferences.getBoolean(BoostPreferences.KEY_PERFORMANCE_PRIORITY, true)
    )

    private fun resetAndroidGameMode(target: GameTarget, mode: Mode): ShResult? =
        GameModeController.reset(target.packageName, mode)

    private fun buildRobloxJson(fps: Int, preset: Preset): String {
        val sb = StringBuilder()
        sb.append("{\"DFIntTaskSchedulerTargetFps\":").append(fps)
        when (preset) {
            Preset.KEEP -> Unit
            Preset.MAX -> {
                sb.append(",\"DFFlagTextureQualityOverrideEnabled\":true")
                sb.append(",\"DFIntTextureQualityOverride\":1")
                sb.append(",\"DFIntCSGLevelOfDetailSwitchingDistance\":100")
                sb.append(",\"DFIntCSGLevelOfDetailSwitchingDistanceL12\":75")
                sb.append(",\"DFIntCSGLevelOfDetailSwitchingDistanceL23\":100")
                sb.append(",\"DFIntCSGLevelOfDetailSwitchingDistanceL34\":150")
                sb.append(",\"FIntFRMMaxGrassDistance\":0")
                sb.append(",\"FIntDebugForceMSAASamples\":1")
                sb.append(",\"DFIntDebugFRMQualityLevelOverride\":1")
            }
            Preset.BALANCED -> {
                sb.append(",\"DFFlagTextureQualityOverrideEnabled\":true")
                sb.append(",\"DFIntTextureQualityOverride\":2")
                sb.append(",\"DFIntCSGLevelOfDetailSwitchingDistance\":400")
                sb.append(",\"DFIntCSGLevelOfDetailSwitchingDistanceL12\":200")
                sb.append(",\"DFIntCSGLevelOfDetailSwitchingDistanceL23\":350")
                sb.append(",\"DFIntCSGLevelOfDetailSwitchingDistanceL34\":500")
                sb.append(",\"FIntFRMMaxGrassDistance\":200")
                sb.append(",\"FIntDebugForceMSAASamples\":2")
                sb.append(",\"DFIntDebugFRMQualityLevelOverride\":5")
            }
        }
        return sb.append("}").toString()
    }

    private fun applySelectedGame(launchAfter: Boolean) {
        val target = selectedTarget
        if (target.packageName.isBlank() || !isPackageInstalled(target.packageName)) {
            log("Choose an installed game first.")
            return
        }
        val fps = selectedFps()
        val downscale = selectedDownscale()
        saveSelectedSettings()
        val mode = currentMode()

        if (target.kind == GameKind.ROBLOX) {
            applyRoblox(target, mode, fps, downscale, launchAfter)
        } else {
            applyOtherGame(target, mode, fps, downscale, launchAfter)
        }
    }

    private fun applyRoblox(
        target: GameTarget,
        mode: Mode,
        fps: Int,
        downscale: String,
        launchAfter: Boolean
    ) {
        val preset = selectedPreset()
        val json = buildRobloxJson(fps, preset)
        val totalSteps = if (mode == Mode.ROOT) 4 else 2
        log("Preparing Roblox • $fps FPS • ${preset.name} via ${mode.name}...\nJSON: $json")
        Thread {
            if (!ready(mode)) return@Thread
            val gameMode = configureAndroidGameMode(target, mode, fps, downscale)
            if (gameMode == null) {
                appendLog("\nAndroid Game Mode requires Android 12+; Roblox config will still be attempted.")
            } else {
                appendLog(if (gameMode.ok) "\n${gameMode.out}" else "\nGame Mode unavailable; continuing with best-effort Roblox config.\n${gameMode.out}")
            }
            var anyBoostApplied = gameMode?.ok == true

            appendLog("\n[1/$totalSteps] Writing $FILE_TMP ...")
            val shared = Sh.run(
                mode,
                "mkdir -p /data/local/tmp && printf '%s' '$json' > $FILE_TMP " +
                    "&& chmod 644 $FILE_TMP && ls -l $FILE_TMP && cat $FILE_TMP"
            )
            appendLog(if (shared.ok) "OK:\n${shared.out}" else "FAILED:\n${shared.out}")
            anyBoostApplied = anyBoostApplied || shared.ok

            if (mode == Mode.ROOT) {
                appendLog("\n[2/4] Writing $FILE_PRIVATE ...")
                val privateWrite = Sh.run(
                    mode,
                    "owner=\$(stat -c '%u:%g' /data/data/$ROBLOX) && " +
                        "mkdir -p $DIR_PRIVATE && printf '%s' '$json' > $FILE_PRIVATE " +
                        "&& chmod 644 $FILE_PRIVATE && chown \$owner $DIR_PRIVATE $FILE_PRIVATE " +
                        "&& (restorecon -RF $DIR_PRIVATE 2>/dev/null || true) " +
                        "&& ls -l $FILE_PRIVATE && cat $FILE_PRIVATE"
                )
                appendLog(if (privateWrite.ok) "OK:\n${privateWrite.out}" else "FAILED:\n${privateWrite.out}")
                anyBoostApplied = anyBoostApplied || privateWrite.ok

                appendLog("\n[3/4] Checking experimental Roblox frame-rate file ...")
                val find = Sh.run(
                    mode,
                    "find /data/data/$ROBLOX -name 'GlobalBasicSettings*.xml' 2>/dev/null"
                )
                val files = find.out.lines().map { it.trim() }.filter { it.isNotEmpty() }
                if (files.isEmpty()) {
                    appendLog("No GlobalBasicSettings XML found; skipping optional experimental patch.")
                } else {
                    for (file in files) {
                        val safe = shellQuote(file)
                        val backup = shellQuote("$file.fpschanger.bak")
                        val patch = Sh.run(
                            mode,
                            "owner=\$(stat -c '%u:%g' /data/data/$ROBLOX) || exit 1; " +
                                "if grep -q '<int name=\"FramerateCap\">[0-9]*</int>' $safe; then " +
                                "if [ ! -f $backup ]; then cp -p $safe $backup || exit 1; fi; " +
                                "sed -i 's/<int name=\"FramerateCap\">[0-9]*<\\/int>/" +
                                "<int name=\"FramerateCap\">$fps<\\/int>/' $safe " +
                                "&& chown \$owner $safe " +
                                "&& (restorecon $safe 2>/dev/null || true) " +
                                "&& echo 'Experimental patch written; original backup saved'; " +
                                "else echo 'FramerateCap element not found; file unchanged'; fi"
                        )
                        appendLog("$file:\n${if (patch.ok) "OK" else "FAILED"}: ${patch.out}")
                    }
                }
            }

            if (!anyBoostApplied) {
                appendLog("\nNo Android Game Mode or Roblox config change was accepted. The game was not stopped.")
                return@Thread
            }
            if (!launchAfter) {
                appendLog("\nRequest applied without stopping the game. Roblox may need a manual restart to reload local graphics settings.")
                return@Thread
            }

            val stopStep = if (mode == Mode.ROOT) 4 else 2
            appendLog("\n[$stopStep/$totalSteps] Force-stopping Roblox ...")
            val stopped = Sh.run(mode, "am force-stop ${shellQuote(ROBLOX)} && echo 'Roblox force-stopped'")
            appendLog(if (stopped.ok) "OK:\n${stopped.out}" else "FAILED:\n${stopped.out}")
            if (!stopped.ok) {
                appendLog("\nClose Roblox manually so it reloads the settings, then reopen it.")
                return@Thread
            }
            appendLog(
                "\nSet Roblox's in-game Settings > Frame Rate to the highest option shown. " +
                    "Current Roblox clients may ignore local flags; Android Game Mode is also best-effort."
            )
            if (launchAfter) runOnUiThread { launchTarget(target) }
        }.start()
    }

    private fun applyOtherGame(
        target: GameTarget,
        mode: Mode,
        fps: Int,
        downscale: String,
        launchAfter: Boolean
    ) {
        log("Setting ${target.name} • target $fps FPS • resolution $downscale via ${mode.name}...")
        Thread {
            if (!ready(mode)) return@Thread
            val gameMode = configureAndroidGameMode(target, mode, fps, downscale)
            when {
                gameMode == null -> appendLog("Android Game Mode needs Android 12+; set FPS in the game's own settings.")
                gameMode.ok -> appendLog("OK:\n${gameMode.out}")
                else -> appendLog("Game-specific FPS mode unavailable; use the in-game settings.\n${gameMode.out}")
            }
            if (!launchAfter) {
                appendLog("\nNo game files were changed. This setting only works where Android Game Mode is supported.")
                return@Thread
            }
            appendLog("\nRestarting ${target.name} ...")
            val stopped = Sh.run(
                mode,
                "am force-stop ${shellQuote(target.packageName)} && echo 'Stopped selected game'"
            )
            appendLog(if (stopped.ok) "OK:\n${stopped.out}" else "FAILED:\n${stopped.out}")
            if (!stopped.ok) {
                appendLog("\nCould not stop ${target.name}. Close it manually, then reopen it.")
                return@Thread
            }
            appendLog("\nIn-game FPS controls and device thermal limits still apply; launching ${target.name}.")
            runOnUiThread { launchTarget(target) }
        }.start()
    }

    private fun shellQuote(value: String): String = "'${value.replace("'", "'\\''")}'"

    private fun resetSelectedGame() {
        val target = selectedTarget
        if (target.packageName.isBlank()) {
            log("Choose an installed game first.")
            return
        }
        val mode = currentMode()
        log("Resetting ${target.name} game mode and saved settings...")
        Thread {
            if (!ready(mode)) return@Thread
            val gameMode = resetAndroidGameMode(target, mode)
            when {
                gameMode == null -> appendLog("Android Game Mode reset is available on Android 12+.")
                gameMode.ok -> appendLog("Game Mode reset:\n${gameMode.out}")
                else -> appendLog("Game Mode reset unavailable for this app/device:\n${gameMode.out}")
            }

            if (target.kind == GameKind.ROBLOX) {
                val remove = Sh.run(
                    mode,
                    "rm -f $FILE_TMP && am force-stop ${shellQuote(ROBLOX)} && echo 'Roblox shared override removed'"
                )
                appendLog(if (remove.ok) "Roblox config:\n${remove.out}" else "Roblox config removal failed:\n${remove.out}")
                if (mode == Mode.ROOT) {
                    val privateConfig = Sh.run(mode, "rm -f $FILE_PRIVATE && echo 'Private Roblox config removed'")
                    appendLog(if (privateConfig.ok) privateConfig.out else "Private config removal failed: ${privateConfig.out}")
                    restoreRobloxXmlBackups(mode)
                }
            }

            gamePreferences.edit()
                .remove(fpsPreferenceKey(target.packageName))
                .remove(scalePreferenceKey(target.packageName))
                .apply()
            runOnUiThread {
                updateFpsChoices()
                updateScaleOptions()
            }
            appendLog("\nSaved FPS/downscale choice reset. Thermal safeguards remain controlled by Android.")
        }.start()
    }

    private fun restoreRobloxXmlBackups(mode: Mode) {
        val restore = Sh.run(
            mode,
            "owner=\$(stat -c '%u:%g' /data/data/$ROBLOX) || exit 1; " +
                "find /data/data/$ROBLOX -type f " +
                "-name 'GlobalBasicSettings*.xml.fpschanger.bak' 2>/dev/null | " +
                "while IFS= read -r bak; do " +
                "target=\"\${bak%.fpschanger.bak}\"; " +
                "if cp -p \"\$bak\" \"\$target\"; then " +
                "chown \$owner \"\$target\" && " +
                "(restorecon \"\$target\" 2>/dev/null || true) && " +
                "rm -f \"\$bak\" && echo \"Restored \$target\"; " +
                "else echo \"Failed to restore \$target\"; fi; done"
        )
        appendLog(
            if (restore.ok) "XML backup restore:\n${restore.out.ifBlank { "No experimental XML backup to restore." }}"
            else "XML backup restore failed:\n${restore.out}"
        )
    }

    private fun showStatus() {
        val target = selectedTarget
        if (target.packageName.isBlank()) {
            log("Choose an installed game first.")
            return
        }
        val mode = currentMode()
        updateDeviceInfo()
        log("Status for ${target.name} via ${mode.name}...")
        Thread {
            if (!ready(mode)) return@Thread
            val command = if (target.kind == GameKind.ROBLOX) {
                if (mode == Mode.ROOT) {
                    "id; echo '--- shared Roblox config ---'; ls -l $FILE_TMP 2>&1; cat $FILE_TMP 2>&1; " +
                        "echo; echo '--- private Roblox config ---'; ls -l $FILE_PRIVATE 2>&1; cat $FILE_PRIVATE 2>&1; " +
                        "echo; echo '--- experimental FramerateCap ---'; " +
                        "find /data/data/$ROBLOX -name 'GlobalBasicSettings*.xml' " +
                        "-exec grep -H 'FramerateCap' {} \\; 2>/dev/null | head -20; " +
                        "echo '--- XML backups ---'; find /data/data/$ROBLOX " +
                        "-name 'GlobalBasicSettings*.xml.fpschanger.bak' 2>/dev/null | head -20"
                } else {
                    "id; echo '--- shared Roblox config ---'; ls -l $FILE_TMP 2>&1; cat $FILE_TMP 2>&1"
                }
            } else {
                "id; echo '--- selected game package ---'; pm path ${shellQuote(target.packageName)} 2>&1"
            }
            val gameModeStatus = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                "; echo '--- Android Game Mode ---'; cmd game list-modes ${shellQuote(target.packageName)} 2>&1; " +
                    "cmd game list-configs ${shellQuote(target.packageName)} 2>&1"
            } else {
                "; echo 'Android Game Mode requires Android 12+'"
            }
            val result = Sh.run(mode, command + gameModeStatus)
            appendLog(if (result.ok) "OK:\n${result.out}" else "FAILED:\n${result.out}")
        }.start()
    }

    private fun launchTarget(target: GameTarget) {
        val intent = packageManager.getLaunchIntentForPackage(target.packageName)
        if (intent != null) {
            startActivity(intent)
            appendLog("Launched ${target.name}.")
        } else {
            appendLog("${target.name} has no launch activity. Open it manually from your app drawer.")
        }
    }

    private fun log(message: String) {
        runOnUiThread { logView.text = message }
    }

    private fun appendLog(message: String) {
        runOnUiThread {
            val previous = logView.text.toString()
            logView.text = if (previous.isBlank() || previous == "Ready.") message else previous + "\n" + message
        }
    }
}
