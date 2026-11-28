package official.fps.changer

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.widget.ArrayAdapter
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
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
        val kind: GameKind
    )

    private companion object {
        const val FILE_TMP = "/data/local/tmp/ClientAppSettings.json"
        const val DIR_PRIVATE = "/data/data/com.roblox.client/files/exe/ClientSettings"
        const val FILE_PRIVATE = "$DIR_PRIVATE/ClientAppSettings.json"
        const val ROBLOX = "com.roblox.client"
        const val MOBILE_LEGENDS = "com.mobile.legends"
        val FPS_VALUES = listOf(30, 60, 90, 120)
    }

    private lateinit var modeToggle: MaterialButtonToggleGroup
    private lateinit var presetToggle: MaterialButtonToggleGroup
    private lateinit var gameDropdown: MaterialAutoCompleteTextView
    private lateinit var fpsDropdown: MaterialAutoCompleteTextView
    private lateinit var logView: TextView
    private lateinit var screenInfoView: TextView
    private lateinit var gameGuideView: TextView
    private lateinit var actionHintView: TextView
    private lateinit var robloxControls: View
    private lateinit var btnApplyLaunch: MaterialButton
    private lateinit var btnApply: MaterialButton
    private lateinit var btnRemove: MaterialButton

    private var gameTargets: List<GameTarget> = emptyList()
    private lateinit var selectedTarget: GameTarget
    private var currentRefreshHz = 60
    private var maxSupportedHz = 60
    private var fpsChoices = listOf(30, 60)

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
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        modeToggle = findViewById(R.id.modeToggle)
        presetToggle = findViewById(R.id.presetToggle)
        gameDropdown = findViewById(R.id.gameDropdown)
        fpsDropdown = findViewById(R.id.fpsDropdown)
        logView = findViewById(R.id.logView)
        screenInfoView = findViewById(R.id.screenInfoView)
        gameGuideView = findViewById(R.id.gameGuideView)
        actionHintView = findViewById(R.id.actionHintView)
        robloxControls = findViewById(R.id.robloxControls)
        btnApplyLaunch = findViewById(R.id.btnApplyLaunch)
        btnApply = findViewById(R.id.btnApply)
        btnRemove = findViewById(R.id.btnRemove)

        updateDisplayRates()
        gameTargets = findGameTargets()
        selectedTarget = chooseDefaultTarget()
        gameDropdown.setAdapter(
            ArrayAdapter(
                this,
                android.R.layout.simple_dropdown_item_1line,
                gameTargets.map { it.name }
            )
        )
        gameDropdown.setText(selectedTarget.name, false)
        updateFpsChoices()
        updateSelectedGameUi()

        gameDropdown.setOnItemClickListener { _, _, position, _ ->
            gameTargets.getOrNull(position)?.let { target ->
                selectedTarget = target
                updateSelectedGameUi()
                log("Selected ${target.name}. Review its game tips, then choose an action.")
            }
        }

        findViewById<View>(R.id.btnUseScreenHz).setOnClickListener {
            val fps = fpsChoices.minByOrNull { abs(it - currentRefreshHz) } ?: fpsChoices.last()
            fpsDropdown.setText("$fps FPS", false)
            log("Selected $fps FPS, closest to the display's current ${currentRefreshHz} Hz rate.")
        }
        findViewById<View>(R.id.btnDisplaySettings).setOnClickListener {
            try {
                startActivity(Intent(Settings.ACTION_DISPLAY_SETTINGS))
            } catch (_: Exception) {
                log("Open phone Settings > Display and enable its highest refresh-rate option, if available.")
            }
        }

        Shizuku.addRequestPermissionResultListener(permListener)
        findViewById<View>(R.id.btnApplyLaunch).setOnClickListener { applySelectedGame(launchAfter = true) }
        findViewById<View>(R.id.btnApply).setOnClickListener { applySelectedGame(launchAfter = false) }
        findViewById<View>(R.id.btnRemove).setOnClickListener {
            if (selectedTarget.kind == GameKind.ROBLOX) removeRobloxOverride() else resetGameMode()
        }
        findViewById<View>(R.id.btnStatus).setOnClickListener { showStatus() }

        log(
            "Ready • ${selectedTarget.name}: ${if (isPackageInstalled(selectedTarget.packageName)) "installed" else "not installed"}\n" +
                "Shizuku is selected by default; root is not required. Select a game or app above."
        )
    }

    override fun onResume() {
        super.onResume()
        if (::screenInfoView.isInitialized) {
            val previousFps = fpsDropdown.text.toString().filter { it.isDigit() }.toIntOrNull()
            updateDisplayRates()
            updateFpsChoices(previousFps)
            updateDeviceInfo()
        }
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(permListener)
        super.onDestroy()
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
        fpsChoices = FPS_VALUES.filter { it <= maxSupportedHz }.ifEmpty { listOf(30) }
        fpsDropdown.setAdapter(
            ArrayAdapter(
                this,
                android.R.layout.simple_dropdown_item_1line,
                fpsChoices.map { "$it FPS" }
            )
        )
        val chosen = preserve?.takeIf { it in fpsChoices }
            ?: fpsChoices.minByOrNull { abs(it - currentRefreshHz) }
            ?: fpsChoices.last()
        fpsDropdown.setText("$chosen FPS", false)
    }

    @Suppress("DEPRECATION")
    private fun findGameTargets(): List<GameTarget> {
        val known = linkedMapOf(
            ROBLOX to GameTarget("Roblox", ROBLOX, GameKind.ROBLOX),
            MOBILE_LEGENDS to GameTarget("Mobile Legends: Bang Bang", MOBILE_LEGENDS, GameKind.MOBILE_LEGENDS)
        )
        val discovered = linkedMapOf<String, GameTarget>()
        try {
            val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            for (resolveInfo in packageManager.queryIntentActivities(launcherIntent, 0)) {
                val appInfo = resolveInfo.activityInfo?.applicationInfo ?: continue
                val pkg = appInfo.packageName ?: continue
                if (pkg == packageName || pkg == "moe.shizuku.privileged.api" || pkg in known || pkg in discovered) continue
                val isSystemApp = appInfo.flags and
                    (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
                if (isSystemApp) continue
                val label = appInfo.loadLabel(packageManager)?.toString()?.trim().orEmpty()
                if (label.isEmpty()) continue
                discovered[pkg] = GameTarget(label, pkg, GameKind.OTHER)
            }
        } catch (_: Throwable) {
            // Known game profiles remain available even if package visibility is limited.
        }
        return known.values.toList() + discovered.values.sortedBy { it.name.lowercase() }
    }

    private fun chooseDefaultTarget(): GameTarget =
        gameTargets.firstOrNull { it.kind == GameKind.ROBLOX && isPackageInstalled(it.packageName) }
            ?: gameTargets.firstOrNull { it.kind == GameKind.MOBILE_LEGENDS && isPackageInstalled(it.packageName) }
            ?: gameTargets.firstOrNull { it.kind == GameKind.OTHER && isPackageInstalled(it.packageName) }
            ?: gameTargets.first()

    @Suppress("DEPRECATION")
    private fun isPackageInstalled(pkg: String): Boolean = try {
        packageManager.getPackageInfo(pkg, 0)
        true
    } catch (_: Throwable) {
        false
    }

    private fun updateSelectedGameUi() {
        val isRoblox = selectedTarget.kind == GameKind.ROBLOX
        robloxControls.visibility = if (isRoblox) View.VISIBLE else View.GONE
        btnRemove.visibility = View.VISIBLE
        btnRemove.text = if (isRoblox) "Remove override" else "Reset game mode"
        btnApplyLaunch.text = if (isRoblox) "Apply & Launch Roblox" else "Boost & Launch Game"
        btnApply.text = if (isRoblox) "Apply only" else "Set performance mode"
        actionHintView.text = if (isRoblox) {
            "Requests Android Game Mode performance if supported, writes best-effort Roblox settings, then restarts the game."
        } else {
            "Requests Android Game Mode performance if supported. The game's own FPS/graphics settings still control its cap; no game files are modified."
        }
        gameGuideView.text = gameGuide(selectedTarget)
        updateDeviceInfo()
    }

    private fun gameGuide(target: GameTarget): String = when (target.kind) {
        GameKind.ROBLOX ->
            "Roblox: in the game, open the top-left menu > Settings > Frame Rate and select the highest option shown. Set Graphics to Manual and lower it if FPS dips. The local config is best-effort and may be ignored by Roblox."
        GameKind.MOBILE_LEGENDS ->
            "Mobile Legends: open Settings > Graphics and choose the highest Frame Rate option available. If it stutters, lower graphics quality and close overlays. This app requests Android's Game Mode performance profile when supported; Samsung Game Booster's Performance option may also help if available. It cannot unlock unsupported frame rates or edit MLBB's protected files."
        GameKind.OTHER ->
            "${target.name}: use the game's own Frame Rate / Graphics settings and lower effects if it stutters. FPS Changer requests Android Game Mode performance when supported, and can stop/launch the app through Shizuku; it never assumes or writes game-specific config files."
    }

    private fun updateDeviceInfo() {
        if (!::screenInfoView.isInitialized) return
        val installed = if (isPackageInstalled(selectedTarget.packageName)) "installed" else "not installed"
        val powerManager = getSystemService(POWER_SERVICE) as? PowerManager
        val saver = if (powerManager?.isPowerSaveMode == true) "ON" else "off"
        val thermal = thermalSummary(powerManager)
        screenInfoView.text =
            "Display: $currentRefreshHz Hz now / $maxSupportedHz Hz max • Battery saver: $saver • Thermal: $thermal\n" +
                "${selectedTarget.name}: $installed"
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

    private fun currentMode(): Mode =
        if (modeToggle.checkedButtonId == R.id.btnModeShizuku) Mode.SHIZUKU else Mode.ROOT

    private fun selectedPreset(): Preset = when (presetToggle.checkedButtonId) {
        R.id.btnPresetBalanced -> Preset.BALANCED
        R.id.btnPresetKeep -> Preset.KEEP
        else -> Preset.MAX
    }

    private fun selectedFps(): Int {
        val parsed = fpsDropdown.text.toString().filter { it.isDigit() }.toIntOrNull()
        return parsed?.takeIf { it in fpsChoices } ?: fpsChoices.last()
    }

    /** Requests the platform's performance/baseline game mode when Android exposes it. */
    private fun setAndroidGameMode(target: GameTarget, mode: Mode, performance: Boolean): ShResult? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        val gameMode = if (performance) "performance" else "standard"
        return Sh.run(mode, "cmd game mode $gameMode ${shellQuote(target.packageName)}")
    }

    /** Returns true if the selected backend is ready. */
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
        if (!isPackageInstalled(target.packageName)) {
            log("${target.name} is not installed. Install it, then choose it again.")
            return
        }
        if (target.kind == GameKind.ROBLOX) {
            applyRoblox(target, launchAfter)
        } else {
            restartOtherGame(target, launchAfter)
        }
    }

    private fun applyRoblox(target: GameTarget, launchAfter: Boolean) {
        val mode = currentMode()
        val fps = selectedFps()
        val preset = selectedPreset()
        val json = buildRobloxJson(fps, preset)
        val totalSteps = if (mode == Mode.ROOT) 4 else 2
        log("Preparing Roblox at $fps FPS (preset ${preset.name}) via ${mode.name}...\nJSON: $json")
        Thread {
            if (!ready(mode)) return@Thread

            val gameMode = setAndroidGameMode(target, mode, performance = true)
            if (gameMode == null) {
                appendLog("\nAndroid Game Mode needs Android 12+; skipping it.")
            } else {
                appendLog(
                    if (gameMode.ok) "\nAndroid Game Mode: performance requested. ${gameMode.out}"
                    else "\nAndroid Game Mode unavailable for Roblox on this device; continuing. ${gameMode.out}"
                )
            }

            appendLog("\n[1/$totalSteps] Writing $FILE_TMP ...")
            val shared = Sh.run(
                mode,
                "mkdir -p /data/local/tmp && printf '%s' '$json' > $FILE_TMP " +
                    "&& chmod 644 $FILE_TMP && ls -l $FILE_TMP && cat $FILE_TMP"
            )
            appendLog(if (shared.ok) "OK:\n${shared.out}" else "FAILED:\n${shared.out}")
            var configWritten = shared.ok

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
                configWritten = configWritten || privateWrite.ok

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

            if (!configWritten) {
                appendLog("\nNo Roblox config was written. Roblox was not stopped or launched. Check Shizuku service and permission.")
                return@Thread
            }

            val stopStep = if (mode == Mode.ROOT) 4 else 2
            appendLog("\n[$stopStep/$totalSteps] Force-stopping Roblox ...")
            val stopped = Sh.run(mode, "am force-stop ${shellQuote(ROBLOX)} && echo 'Roblox force-stopped'")
            appendLog(if (stopped.ok) "OK:\n${stopped.out}" else "FAILED:\n${stopped.out}")
            if (!stopped.ok) {
                appendLog("\nConfig was written, but Roblox could not be stopped. Close it manually, then reopen it.")
                return@Thread
            }

            appendLog(
                "\nDone. Inside Roblox open the top-left menu > Settings > Frame Rate " +
                    "and choose the highest option shown. The local flags may be ignored by Roblox."
            )
            if (launchAfter) runOnUiThread { launchTarget(target) }
        }.start()
    }

    private fun restartOtherGame(target: GameTarget, launchAfter: Boolean) {
        val mode = currentMode()
        log("Preparing ${target.name} via ${mode.name}. No game files will be changed.")
        Thread {
            if (!ready(mode)) return@Thread

            val gameMode = setAndroidGameMode(target, mode, performance = true)
            if (gameMode == null) {
                appendLog("Android Game Mode requires Android 12+; use the game's own performance settings.")
            } else if (gameMode.ok) {
                appendLog("Android Game Mode: performance requested. ${gameMode.out}")
            } else {
                appendLog("Android Game Mode is unavailable for ${target.name} on this device; continuing with in-game settings. ${gameMode.out}")
            }

            if (!launchAfter) {
                appendLog("\nNo game files were changed. Set the Frame Rate / Graphics inside ${target.name}.")
                return@Thread
            }

            appendLog("\nStopping ${target.name} before launch ...")
            val result = Sh.run(
                mode,
                "am force-stop ${shellQuote(target.packageName)} && echo 'Stopped ${target.name}'"
            )
            appendLog(if (result.ok) "OK:\n${result.out}" else "FAILED:\n${result.out}")
            if (!result.ok) {
                appendLog("\nCould not restart this app. Check that Shizuku is running and permission is granted.")
                return@Thread
            }
            appendLog(
                "\nNo game files were modified. Configure FPS / Graphics in ${target.name}; " +
                    "launching it now."
            )
            runOnUiThread { launchTarget(target) }
        }.start()
    }

    private fun shellQuote(value: String): String = "'${value.replace("'", "'\\''")}'"

    private fun removeRobloxOverride() {
        if (selectedTarget.kind != GameKind.ROBLOX) {
            log("There is no Roblox override for the selected app.")
            return
        }
        val mode = currentMode()
        val target = selectedTarget
        log("Removing Roblox's local override via ${mode.name}...")
        Thread {
            if (!ready(mode)) return@Thread
            val gameMode = setAndroidGameMode(target, mode, performance = false)
            if (gameMode == null) {
                appendLog("Android Game Mode reset requires Android 12+.")
            } else {
                appendLog(if (gameMode.ok) "Game mode reset:\n${gameMode.out}" else "Game mode reset unavailable:\n${gameMode.out}")
            }
            val shared = Sh.run(
                mode,
                "rm -f $FILE_TMP && am force-stop ${shellQuote(ROBLOX)} && echo 'Shared config removed; Roblox stopped'"
            )
            appendLog(if (shared.ok) "OK:\n${shared.out}" else "FAILED:\n${shared.out}")
            if (mode == Mode.ROOT) {
                val privateConfig = Sh.run(mode, "rm -f $FILE_PRIVATE && echo 'Private config removed'")
                appendLog(if (privateConfig.ok) "Private config: ${privateConfig.out}" else "Private config failed: ${privateConfig.out}")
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
        }.start()
    }

    private fun resetGameMode() {
        val target = selectedTarget
        val mode = currentMode()
        if (!isPackageInstalled(target.packageName)) {
            log("${target.name} is not installed.")
            return
        }
        log("Resetting ${target.name} to standard Android Game Mode...")
        Thread {
            if (!ready(mode)) return@Thread
            val result = setAndroidGameMode(target, mode, performance = false)
            when {
                result == null -> appendLog("Android Game Mode reset requires Android 12 or newer.")
                result.ok -> appendLog("Game mode reset to standard:\n${result.out}")
                else -> appendLog("Standard Game Mode is unavailable for this app/device:\n${result.out}")
            }
        }.start()
    }

    private fun showStatus() {
        val target = selectedTarget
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
                "id; echo '--- selected app path ---'; pm path ${shellQuote(target.packageName)} 2>&1; " +
                    "echo 'No generic game settings file is written by FPS Changer.'"
            }
            val gameModeStatus = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                "; echo '--- Android Game Mode ---'; cmd game list-modes ${shellQuote(target.packageName)} 2>&1"
            } else {
                "; echo 'Android Game Mode is available on Android 12+'"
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
