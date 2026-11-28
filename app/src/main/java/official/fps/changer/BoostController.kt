package official.fps.changer

import android.content.Context
import android.os.Build
import java.util.concurrent.CountDownLatch

/**
 * Applies and restores a [BoostPlan] for exactly one package.
 *
 * Rules this file enforces:
 *  - A package name is validated before it ever reaches a shell. A blank or malformed name
 *    aborts the whole run rather than falling through to a command with an empty argument.
 *  - Android Game Mode commands are always addressable to the selected package: there is no
 *    `pkg -A -r`, no wildcard, and nothing that iterates installed apps.
 *  - System-wide extras (Do Not Disturb, Private DNS) are opt-in per game and their previous
 *    values are stored before they are changed, so [restore] always puts them back.
 *  - Background-app actions are opt-in, restricted to a conservative list, and skip system
 *    apps, Google Play services, Shizuku, keyboards, launchers and the selected game itself.
 */
object BoostController {

    private val packageNamePattern = Regex("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+")

    /** One line of the boost report. [ok] is null for notes. */
    data class Step(val label: String, val detail: String, val ok: Boolean?)

    data class Report(
        val packageName: String,
        val steps: List<Step>,
        val durationMs: Long,
    ) {
        val anySuccess: Boolean get() = steps.any { it.ok == true }
    }

    fun isValidPackageName(value: String): Boolean =
        value.isNotBlank() && packageNamePattern.matches(value)

    /**
     * Runs the plan for [packageName]. Every callback happens on the calling thread's stack
     * (i.e. whatever background thread the caller used), so the UI must post itself.
     */
    fun apply(
        context: Context,
        packageName: String,
        plan: BoostPlan,
        listener: (Step) -> Unit = {},
        done: (Report) -> Unit,
    ) {
        val startedAt = System.currentTimeMillis()
        val steps = mutableListOf<Step>()
        fun record(step: Step) {
            steps += step
            listener(step)
        }

        if (!isValidPackageName(packageName)) {
            record(Step("Verification", "No valid game package is selected, so nothing was run.", false))
            done(Report(packageName, steps, System.currentTimeMillis() - startedAt))
            return
        }
        val prefs = context.getSharedPreferences(BoostPreferences.PER_GAME_STORE, Context.MODE_PRIVATE)
        val spacePrefs = context.getSharedPreferences(BoostPreferences.GAME_SPACE_STORE, Context.MODE_PRIVATE)

        if (PrivilegedShell.transport() == PrivilegedShell.Transport.NONE) {
            record(Step("Privileged shell", "Shizuku is not running or has not been granted access. No commands were sent.", false))
            done(Report(packageName, steps, System.currentTimeMillis() - startedAt))
            return
        }

        // ── 1. Verify the target exists on this device ────────────────────────────
        val installed = isInstalled(context, packageName)
        record(
            Step(
                "Verification",
                if (installed) "Target confirmed: $packageName" else "$packageName is not installed; commands still target it only.",
                installed
            )
        )

        // ── 2. Android Game Mode, per package ─────────────────────────────────────
        if (plan.gameMode) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                record(Step("Android Game Mode", "Android 12+ is required for cmd game. Skipped.", null))
            } else {
                val fps = plan.fps.coerceIn(30, 240)
                val scale = plan.scale.takeIf { it in BoostPlan.SCALE_VALUES } ?: BoostPlan.SCALE_OFF
                val quoted = shellQuote(packageName)
                var activated = false

                if (plan.preferPerformance) {
                    val config = shell("cmd game set --mode 2 --fps $fps --downscale $scale $quoted")
                    val activate = if (config.ok) shell("cmd game mode performance $quoted") else null
                    if (activate?.ok == true) {
                        record(Step("Game Mode • Performance", "$fps FPS • downscale $scale\n$quoted", true))
                        activated = true
                    } else {
                        record(
                            Step(
                                "Game Mode • Performance",
                                (config.text.ifBlank { activate?.text.orEmpty() }).ifBlank { "Not supported on this build." },
                                false
                            )
                        )
                    }
                }

                if (!activated) {
                    val config = shell("cmd game set --mode 4 --fps $fps --downscale $scale $quoted")
                    val activate = if (config.ok) shell("cmd game mode custom $quoted") else null
                    if (activate?.ok == true) {
                        record(Step("Game Mode • Custom", "$fps FPS • downscale $scale\n$quoted", true))
                        activated = true
                    } else {
                        record(
                            Step(
                                "Game Mode • Custom",
                                (config.text.ifBlank { activate?.text.orEmpty() }).ifBlank { "Not supported on this build." },
                                false
                            )
                        )
                    }
                }

                if (!activated && plan.preferPerformance) {
                    val fallback = shell("cmd game mode performance $quoted")
                    record(
                        Step(
                            "Game Mode • Fallback",
                            fallback.text.ifBlank { "Performance mode was not accepted." },
                            fallback.ok
                        )
                    )
                }
            }
        }

        // ── 3. Keep the game at the front of App Standby (package-scoped) ─────────
        if (plan.prioritizeGame) {
            val standby = shell("am set-standby-bucket ${shellQuote(packageName)} active")
            record(
                Step(
                    "App Standby • Active",
                    standby.text.ifBlank { "Game marked active in App Standby." },
                    standby.ok
                )
            )
        }

        // ── 4. Stop heavy background apps once (opt-in) ───────────────────────────
        if (plan.stopBackgroundApps) {
            val targets = BackgroundApps.stoppable(context, packageName)
            if (targets.isEmpty()) {
                record(Step("Background apps", "No heavy background apps from the curated list are running.", null))
            } else {
                val stopped = mutableListOf<String>()
                for (pkg in targets) {
                    if (!isValidPackageName(pkg) || pkg == packageName) continue
                    val r = shell("am force-stop $pkg", timeout = 12)
                    if (r.ok) stopped += pkg
                }
                spacePrefs.edit()
                    .putStringSet(BoostPreferences.KEY_SESSION_STOPPED_APPS, stopped.toSet())
                    .apply()
                record(
                    Step(
                        "Background apps",
                        if (stopped.isEmpty()) "Nothing could be stopped with current privileges."
                        else "Stopped ${stopped.size} app(s):\n" + stopped.joinToString("\n"),
                        stopped.isNotEmpty()
                    )
                )
            }
        }

        // ── 5. Freeze heavy background apps (root only, opt-in) ───────────────────
        if (plan.freezeBackgroundApps) {
            if (!PrivilegedShell.rootReady()) {
                record(Step("Freeze background apps", "Root is required to freeze apps. Skipped.", false))
            } else {
                val targets = BackgroundApps.stoppable(context, packageName).take(6)
                val frozen = mutableListOf<String>()
                for (pkg in targets) {
                    if (!isValidPackageName(pkg) || pkg == packageName) continue
                    val r = shell("pm disable-user --user 0 $pkg", timeout = 12, preferRoot = true)
                    if (r.ok) frozen += pkg
                }
                spacePrefs.edit()
                    .putStringSet(BoostPreferences.KEY_SESSION_STOPPED_APPS, frozen.toSet())
                    .apply()
                record(
                    Step(
                        "Freeze background apps",
                        if (frozen.isEmpty()) "Nothing was frozen."
                        else "Frozen until you stop the session:\n" + frozen.joinToString("\n"),
                        frozen.isNotEmpty()
                    )
                )
            }
        }

        // ── 6. Do Not Disturb (system-wide, opt-in, restored later) ───────────────
        if (plan.doNotDisturb) {
            saveOnce(spacePrefs, BoostPreferences.KEY_SESSION_SAVED_ZEN, shell("settings get global zen_mode").text)
            val r = shell("settings put global zen_mode 1")
            record(Step("Do Not Disturb", if (r.ok) "Notification sound and vibration silenced for the session." else r.text, r.ok))
        }

        // ── 7. Private DNS (system-wide, opt-in, restored later) ──────────────────
        if (plan.cloudflareDns) {
            saveOnce(spacePrefs, BoostPreferences.KEY_SESSION_SAVED_DNS_MODE, shell("settings get global private_dns_mode").text)
            saveOnce(
                spacePrefs,
                BoostPreferences.KEY_SESSION_SAVED_DNS_SPECIFIER,
                shell("settings get global private_dns_specifier").text
            )
            val mode = shell("settings put global private_dns_mode hostname")
            val host = shell("settings put global private_dns_specifier one.one.one.one")
            record(
                Step(
                    "Private DNS • Cloudflare",
                    if (mode.ok && host.ok) "Resolver set to one.one.one.one; restored when the session ends."
                    else (mode.text + " " + host.text).trim(),
                    mode.ok && host.ok
                )
            )
        }

        // ── 8. Persist the session so restore is always possible ──────────────────
        spacePrefs.edit()
            .putBoolean(BoostPreferences.KEY_SESSION_ACTIVE, true)
            .putString(BoostPreferences.KEY_SESSION_PACKAGE, packageName)
            .putLong(BoostPreferences.KEY_SESSION_STARTED_AT, startedAt)
            .apply()

        val report = Report(packageName, steps, System.currentTimeMillis() - startedAt)
        CommandLog.append(
            context,
            "BOOST",
            packageName,
            steps.joinToString("\n") { "${it.ok?.let { ok -> if (ok) "OK  " else "FAIL" } ?: "INFO"} ${it.label}: ${it.detail.lineSequence().first()}" }
        )
        done(report)
    }

    /** Undoes the game-mode request and every opt-in system change for [packageName]. */
    fun restore(
        context: Context,
        packageName: String,
        listener: (Step) -> Unit = {},
        done: (Report) -> Unit,
    ) {
        val startedAt = System.currentTimeMillis()
        val steps = mutableListOf<Step>()
        fun record(step: Step) {
            steps += step
            listener(step)
        }
        val prefs = context.getSharedPreferences(BoostPreferences.PER_GAME_STORE, Context.MODE_PRIVATE)
        val spacePrefs = context.getSharedPreferences(BoostPreferences.GAME_SPACE_STORE, Context.MODE_PRIVATE)

        if (!isValidPackageName(packageName)) {
            record(Step("Verification", "No valid game package is selected; restoring session-wide changes only.", null))
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val quoted = shellQuote(packageName)
            val reset = shell("cmd game reset $quoted")
            val standard = shell("cmd game mode standard $quoted")
            record(
                Step(
                    "Game Mode • Reset",
                    listOf(reset.text, standard.text).filter { it.isNotBlank() }.joinToString("\n")
                        .ifBlank { "Reset accepted." },
                    reset.ok || standard.ok
                )
            )
        }
        if (isValidPackageName(packageName)) {
            val standby = shell("am set-standby-bucket ${shellQuote(packageName)} working_set")
            record(Step("App Standby", standby.text.ifBlank { "Returned to the normal bucket." }, standby.ok))
        }

        // Everything below is session-wide and must run even if the package changed or was
        // uninstalled between the boost and this restore.

        // Restore DND.
        val savedZen = spacePrefs.getString(BoostPreferences.KEY_SESSION_SAVED_ZEN, null)
        if (savedZen != null) {
            val value = savedZen.trim().toIntOrNull()?.coerceIn(0, 5) ?: 0
            val r = shell("settings put global zen_mode $value")
            record(Step("Do Not Disturb", if (r.ok) "Restored to zen_mode $value." else r.text, r.ok))
            spacePrefs.edit().remove(BoostPreferences.KEY_SESSION_SAVED_ZEN).apply()
        }

        // Restore Private DNS.
        val savedMode = spacePrefs.getString(BoostPreferences.KEY_SESSION_SAVED_DNS_MODE, null)
        if (savedMode != null) {
            val mode = savedMode.trim().takeIf { it in setOf("off", "opportunistic", "hostname") } ?: "opportunistic"
            val r = shell("settings put global private_dns_mode $mode")
            record(Step("Private DNS", if (r.ok) "Restored mode to $mode." else r.text, r.ok))
            val savedHost = spacePrefs.getString(BoostPreferences.KEY_SESSION_SAVED_DNS_SPECIFIER, null)
            if (savedHost != null) {
                val host = savedHost.trim().let { if (it == "null" || it.isBlank()) "" else it }
                if (host.isEmpty()) shell("settings delete global private_dns_specifier")
                else shell("settings put global private_dns_specifier ${shellQuote(host)}")
            }
            spacePrefs.edit()
                .remove(BoostPreferences.KEY_SESSION_SAVED_DNS_MODE)
                .remove(BoostPreferences.KEY_SESSION_SAVED_DNS_SPECIFIER)
                .apply()
        }

        // Unfreeze anything this app froze. `pm enable` needs a privileged uid; try root first
        // and then whatever shell is available, so an app can never be left disabled because
        // root went away between the boost and the restore.
        val frozen = spacePrefs.getStringSet(BoostPreferences.KEY_SESSION_STOPPED_APPS, emptySet()).orEmpty()
        if (frozen.isNotEmpty()) {
            val thawed = mutableListOf<String>()
            val failed = mutableListOf<String>()
            for (app in frozen) {
                if (!isValidPackageName(app)) continue
                val result = shell("pm enable --user 0 $app", timeout = 10, preferRoot = true)
                if (result.ok || result.text.contains("already", ignoreCase = true)) thawed += app
                else failed += app
            }
            record(
                Step(
                    "Unfreeze background apps",
                    when {
                        thawed.isEmpty() && failed.isEmpty() -> "Nothing needed re-enabling."
                        failed.isEmpty() -> "Re-enabled:\n" + thawed.joinToString("\n")
                        else -> "Re-enabled ${thawed.size}. Still disabled:\n" + failed.joinToString("\n")
                    },
                    failed.isEmpty()
                )
            )
        }
        spacePrefs.edit()
            .putBoolean(BoostPreferences.KEY_SESSION_ACTIVE, false)
            .remove(BoostPreferences.KEY_SESSION_PACKAGE)
            .remove(BoostPreferences.KEY_SESSION_STARTED_AT)
            .remove(BoostPreferences.KEY_SESSION_STOPPED_APPS)
            .apply()

        val report = Report(packageName, steps, System.currentTimeMillis() - startedAt)
        CommandLog.append(context, "RESTORE", packageName, steps.joinToString("\n") { it.label })
        done(report)
    }

    /** Runs one shell line synchronously on this thread. */
    private fun shell(command: String, timeout: Long = 20, preferRoot: Boolean = false): PrivilegedShell.Result {
        CommandLog.append(null, "EXEC", null, command)
        val transport = if (preferRoot) PrivilegedShell.Transport.ROOT else PrivilegedShell.Transport.SHIZUKU
        return PrivilegedShell.executeBlocking(command, timeout, transport)
    }

    /**
     * Records the pre-boost value once per session.
     *
     * A value already saved by an earlier boost that has not been restored yet is the true
     * pre-session state (the user's own setting), so it is kept instead of being overwritten
     * with the value this app just applied.
     */
    private fun saveOnce(prefs: android.content.SharedPreferences, key: String, value: String) {
        if (prefs.contains(key)) return
        prefs.edit().putString(key, value.trim()).apply()
    }

    private fun isInstalled(context: Context, packageName: String): Boolean = try {
        context.packageManager.getApplicationInfo(packageName, 0)
        true
    } catch (_: Throwable) {
        false
    }

    fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    /**
     * Small helper so two callers can wait on one shell result without duplicating the
     * latch dance.
     */
    fun await(command: String, timeout: Long = 20): PrivilegedShell.Result {
        var result: PrivilegedShell.Result? = null
        val latch = CountDownLatch(1)
        PrivilegedShell.run(command, timeout) {
            result = it
            latch.countDown()
        }
        latch.await(timeout + 2, java.util.concurrent.TimeUnit.SECONDS)
        return result ?: PrivilegedShell.Result.failure(PrivilegedShell.Kind.TIMEOUT, "No shell response.")
    }
}
