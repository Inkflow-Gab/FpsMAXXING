package official.fps.changer

import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.ArrayAdapter
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import rikka.shizuku.Shizuku
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    private companion object {
        const val FILE_TMP = "/data/local/tmp/ClientAppSettings.json"
        const val DIR_PRIVATE = "/data/data/com.roblox.client/files/exe/ClientSettings"
        const val FILE_PRIVATE = "$DIR_PRIVATE/ClientAppSettings.json"
        const val ROBLOX = "com.roblox.client"
        // Roblox's Android menu supports up to 120 FPS on compatible devices.
        val FPS_VALUES = listOf(30, 60, 90, 120)
    }

    private enum class Preset { MAX, BALANCED, KEEP }

    private lateinit var modeToggle: MaterialButtonToggleGroup
    private lateinit var presetToggle: MaterialButtonToggleGroup
    private lateinit var fpsDropdown: MaterialAutoCompleteTextView
    private lateinit var logView: TextView
    private lateinit var screenInfoView: TextView

    private val permListener = Shizuku.OnRequestPermissionResultListener { _, result ->
        log(
            if (result == PackageManager.PERMISSION_GRANTED) {
                "Shizuku permission granted. Tap the button again."
            } else {
                "Shizuku permission denied."
            }
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        // Keep content clear of the status/navigation bars.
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
        fpsDropdown = findViewById(R.id.fpsDropdown)
        logView = findViewById(R.id.logView)
        screenInfoView = findViewById(R.id.screenInfoView)

        val hz = detectedHz()
        fpsDropdown.setAdapter(
            ArrayAdapter(
                this,
                android.R.layout.simple_dropdown_item_1line,
                FPS_VALUES.map { "$it FPS" }
            )
        )
        // Pick the closest supported Roblox FPS option for this display.
        val defaultFps = FPS_VALUES.minByOrNull { kotlin.math.abs(it - hz) } ?: 120
        fpsDropdown.setText("$defaultFps FPS", false)
        screenInfoView.text = "Your screen: $hz Hz • Roblox: ${if (isRobloxInstalled()) "installed" else "NOT installed"}"

        findViewById<View>(R.id.btnUseScreenHz).setOnClickListener {
            val target = FPS_VALUES.minByOrNull { kotlin.math.abs(it - hz) } ?: 120
            fpsDropdown.setText("$target FPS", false)
            log("Set FPS to $target (closest supported option for your ${hz} Hz screen). Tap Apply & Launch.")
        }
        findViewById<View>(R.id.btnDisplaySettings).setOnClickListener {
            try {
                startActivity(Intent(Settings.ACTION_DISPLAY_SETTINGS))
            } catch (_: Exception) {
                log("Could not open Display settings. Open your phone's Settings app and set refresh rate to 120 Hz / Adaptive.")
            }
        }

        Shizuku.addRequestPermissionResultListener(permListener)

        findViewById<View>(R.id.btnApplyLaunch).setOnClickListener {
            applyFps(launchAfter = true)
        }
        findViewById<View>(R.id.btnApply).setOnClickListener {
            applyFps(launchAfter = false)
        }
        findViewById<View>(R.id.btnRemove).setOnClickListener {
            removeOverride()
        }
        findViewById<View>(R.id.btnStatus).setOnClickListener {
            showStatus()
        }

        log(
            "FPS Changer ready.\n" +
                "Screen: $hz Hz • Device: ${Build.MANUFACTURER} ${Build.MODEL} " +
                "(Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT})\n" +
                "Roblox: ${if (isRobloxInstalled()) "installed" else "NOT installed — install Roblox first"}\n" +
                "Pick Root or Shizuku, choose FPS + preset, then tap Apply & Launch."
        )
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(permListener)
        super.onDestroy()
    }

    // ---------- device helpers ----------

    @Suppress("DEPRECATION")
    private fun detectedHz(): Int = try {
        windowManager.defaultDisplay.refreshRate.roundToInt().coerceIn(30, 360)
    } catch (_: Throwable) {
        120
    }

    @Suppress("DEPRECATION")
    private fun isRobloxInstalled(): Boolean = try {
        packageManager.getPackageInfo(ROBLOX, 0)
        true
    } catch (_: Throwable) {
        false
    }

    private fun selectedFps(): Int {
        val parsed = fpsDropdown.text.toString().filter { it.isDigit() }.toIntOrNull()
        return parsed?.takeIf { it in FPS_VALUES }
            ?: FPS_VALUES.minByOrNull { kotlin.math.abs(it - detectedHz()) }
            ?: 120
    }

    private fun currentMode(): Mode =
        if (modeToggle.checkedButtonId == R.id.btnModeShizuku) Mode.SHIZUKU else Mode.ROOT

    private fun selectedPreset(): Preset = when (presetToggle.checkedButtonId) {
        R.id.btnPresetBalanced -> Preset.BALANCED
        R.id.btnPresetKeep -> Preset.KEEP
        else -> Preset.MAX
    }

    /** Returns true if the chosen backend is usable; otherwise shows why. */
    private fun ready(mode: Mode): Boolean {
        if (mode == Mode.ROOT) return true // libsu reports root failure with a clear message
        if (!Shizuku.pingBinder()) {
            log("Shizuku is not running. Start it first in the Shizuku app.")
            return false
        }
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            Shizuku.requestPermission(1)
            log("Requesting Shizuku permission...")
            return false
        }
        return true
    }

    // ---------- config ----------

    /**
     * Builds ClientAppSettings.json.
     *
     * DFIntTaskSchedulerTargetFps is kept for older clients / Studio, but
     * Roblox removed it from the player-client allowlist on 29 Sep 2025, so
     * current builds silently ignore it. MAX / BALANCED also request lower
     * rendering detail through published allowlisted flags, but Roblox may
     * ignore local ClientAppSettings on Android. These flags cannot override
     * the native in-game cap, device refresh rate, or hardware/thermal limits.
     */
    private fun buildJson(fps: Int, preset: Preset): String {
        val sb = StringBuilder()
        sb.append("{\"DFIntTaskSchedulerTargetFps\":").append(fps)
        when (preset) {
            Preset.KEEP -> Unit // cap only, original graphics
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
        sb.append("}")
        return sb.toString()
    }

    // ---------- actions ----------

    private fun applyFps(launchAfter: Boolean) {
        val mode = currentMode()
        val fps = selectedFps()
        val preset = selectedPreset()
        val json = buildJson(fps, preset)
        val totalSteps = if (mode == Mode.ROOT) 4 else 2
        log("Applying $fps FPS (preset ${preset.name}) via ${mode.name}...\nJSON: $json")
        Thread {
            if (!ready(mode)) return@Thread

            // Shared path is the Shizuku-supported location; no root is needed.
            appendLog("\n[1/$totalSteps] Writing $FILE_TMP ...")
            val shared = Sh.run(
                mode,
                "mkdir -p /data/local/tmp && printf '%s' '$json' > $FILE_TMP " +
                    "&& chmod 644 $FILE_TMP && ls -l $FILE_TMP && cat $FILE_TMP"
            )
            appendLog(if (shared.ok) "OK:\n${shared.out}" else "FAILED:\n${shared.out}")
            var configWritten = shared.ok

            if (mode == Mode.ROOT) {
                // Private path — Root only (shell cannot enter /data/data/...).
                appendLog("\n[2/4] Writing $FILE_PRIVATE ...")
                val privateWrite = Sh.run(
                    mode,
                    "owner=\$(stat -c '%u:%g' /data/data/com.roblox.client) && " +
                        "mkdir -p $DIR_PRIVATE && printf '%s' '$json' > $FILE_PRIVATE " +
                        "&& chmod 644 $FILE_PRIVATE && chown \$owner $DIR_PRIVATE $FILE_PRIVATE " +
                        "&& (restorecon -RF $DIR_PRIVATE 2>/dev/null || true) " +
                        "&& ls -l $FILE_PRIVATE && cat $FILE_PRIVATE"
                )
                appendLog(if (privateWrite.ok) "OK:\n${privateWrite.out}" else "FAILED:\n${privateWrite.out}")
                configWritten = configWritten || privateWrite.ok

                // Experimental Root-only patch. Android's use of this XML is
                // undocumented; keep a first-write backup so Remove can restore it.
                appendLog("\n[3/4] Checking GlobalBasicSettings frame-rate file (experimental) ...")
                val find = Sh.run(
                    mode,
                    "find /data/data/com.roblox.client -name 'GlobalBasicSettings*.xml' 2>/dev/null"
                )
                val files = find.out.lines().map { it.trim() }.filter { it.isNotEmpty() }
                if (files.isEmpty()) {
                    appendLog(
                        "No GlobalBasicSettings XML found. This optional patch is not required; " +
                            "use Roblox Settings > Frame Rate as the reliable control."
                    )
                } else {
                    for (f in files) {
                        val safe = f.replace("'", "'\\''")
                        val backup = "$safe.fpschanger.bak"
                        val patch = Sh.run(
                            mode,
                            "owner=\$(stat -c '%u:%g' /data/data/com.roblox.client) || exit 1; " +
                                "if grep -q '<int name=\"FramerateCap\">[0-9]*</int>' '$safe'; then " +
                                "if [ ! -f '$backup' ]; then cp -p '$safe' '$backup' || exit 1; fi; " +
                                "sed -i 's/<int name=\"FramerateCap\">[0-9]*<\\/int>/" +
                                "<int name=\"FramerateCap\">$fps<\\/int>/' '$safe' " +
                                "&& chown \$owner '$safe' " +
                                "&& (restorecon '$safe' 2>/dev/null || true) " +
                                "&& echo 'Experimental patch written; original backup saved'; " +
                                "else echo 'FramerateCap element not found; file left unchanged'; fi"
                        )
                        appendLog("$f:\n${if (patch.ok) "OK" else "FAILED"}: ${patch.out}")
                    }
                }
            }

            if (!configWritten) {
                appendLog(
                    "\nNo config file was written. Roblox was not stopped or launched. " +
                        "Check that Shizuku is running and FPS Changer has permission."
                )
                return@Thread
            }

            val stopStep = if (mode == Mode.ROOT) 4 else 2
            appendLog("\n[$stopStep/$totalSteps] Force-stopping Roblox ...")
            val stopped = Sh.run(mode, "am force-stop $ROBLOX && echo 'Roblox force-stopped'")
            appendLog(if (stopped.ok) "OK:\n${stopped.out}" else "FAILED:\n${stopped.out}")
            if (!stopped.ok) {
                appendLog("\nConfig was written, but Roblox could not be force-stopped. Close Roblox manually, then launch it again.")
                return@Thread
            }

            appendLog(
                "\nDone. No root is required in Shizuku mode. In Roblox, open " +
                    "the top-left icon > Settings > Frame Rate and choose the highest " +
                    "option shown. Also set Graphics to Manual + low and disable Battery Saver."
            )
            if (launchAfter) {
                runOnUiThread { launchRoblox() }
            }
        }.start()
    }

    private fun removeOverride() {
        val mode = currentMode()
        log("Removing override via ${mode.name}...")
        Thread {
            if (!ready(mode)) return@Thread
            val r1 = Sh.run(
                mode,
                "rm -f $FILE_TMP && am force-stop $ROBLOX && echo 'Shared config removed; Roblox stopped'"
            )
            appendLog(if (r1.ok) "OK:\n${r1.out}" else "FAILED:\n${r1.out}")
            if (mode == Mode.ROOT) {
                val r2 = Sh.run(mode, "rm -f $FILE_PRIVATE && echo 'Private config removed'")
                appendLog(if (r2.ok) "Private path: ${r2.out}" else "Private path failed: ${r2.out}")

                val restore = Sh.run(
                    mode,
                    "owner=\$(stat -c '%u:%g' /data/data/com.roblox.client) || exit 1; " +
                        "find /data/data/com.roblox.client -type f " +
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
            appendLog("Overrides removed. Roblox's in-game Frame Rate choice is separate; change it in Roblox Settings if needed.")
        }.start()
    }

    private fun showStatus() {
        val mode = currentMode()
        val hz = detectedHz()
        log(
            "Status via ${mode.name}...\n" +
                "Screen: $hz Hz • Roblox: ${if (isRobloxInstalled()) "installed" else "NOT installed"}"
        )
        Thread {
            if (!ready(mode)) return@Thread
            val statusCommand = if (mode == Mode.ROOT) {
                "id; echo '--- shared config ---'; ls -l $FILE_TMP 2>&1; cat $FILE_TMP 2>&1; " +
                    "echo; echo '--- private config ---'; ls -l $FILE_PRIVATE 2>&1; cat $FILE_PRIVATE 2>&1; " +
                    "echo; echo '--- experimental FramerateCap value ---'; " +
                    "find /data/data/com.roblox.client -name 'GlobalBasicSettings*.xml' " +
                    "-exec grep -H 'FramerateCap' {} \\; 2>/dev/null | head -20; " +
                    "echo '--- FPS Changer XML backups ---'; " +
                    "find /data/data/com.roblox.client -name 'GlobalBasicSettings*.xml.fpschanger.bak' " +
                    "2>/dev/null | head -20"
            } else {
                "id; echo '--- shared config ---'; ls -l $FILE_TMP 2>&1; cat $FILE_TMP 2>&1; " +
                    "echo 'Private config and XML status require Root; Shizuku shell cannot read /data/data.'"
            }
            val r = Sh.run(mode, statusCommand)
            appendLog(if (r.ok) "OK:\n${r.out}" else "FAILED:\n${r.out}")
            appendLog(
                "Tip: if the tmp file exists but FPS is unchanged, " +
                    "set Frame Rate to max inside Roblox (Settings > Frame Rate) " +
                    "and lower Graphics to Manual."
            )
        }.start()
    }

    private fun launchRoblox() {
        val intent = packageManager.getLaunchIntentForPackage(ROBLOX)
        if (intent != null) {
            startActivity(intent)
            appendLog("Launched Roblox. Set Frame Rate to max in-game now.")
        } else {
            appendLog("Roblox not found. Install Roblox first, then Apply again.")
        }
    }

    // ---------- logging ----------

    private fun log(msg: String) {
        runOnUiThread { logView.text = msg }
    }

    private fun appendLog(msg: String) {
        runOnUiThread {
            val prev = logView.text.toString()
            logView.text = if (prev.isBlank() || prev == "Ready.") msg else prev + "\n" + msg
        }
    }
}
