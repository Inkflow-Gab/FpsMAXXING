package official.fps.changer

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSettings
import org.robolectric.shadows.ShadowLooper

/**
 * Exercises the paths that only run after the user taps something.
 *
 * Every one of these used to be reachable only on a device: starting the HUD service with
 * each notification action, changing the selected game, saving a plan, and reading status.
 * A crash in any of them is now a CI failure.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RuntimeSmokeTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun grantOverlay() = ShadowSettings.setCanDrawOverlays(true)

    @Test
    fun everyServiceActionRunsWithoutCrashing() {
        grantOverlay()
        val actions = listOf(
            null,
            GameSpaceService.ACTION_SYNC_SELECTION,
            GameSpaceService.ACTION_REAPPLY,
            GameSpaceService.ACTION_RESTORE,
            GameSpaceService.ACTION_HIDE_OVERLAY,
            GameSpaceService.ACTION_ENABLE_OVERLAY,
            GameSpaceService.ACTION_TOGGLE_PASSTHROUGH,
        )
        for (action in actions) {
            val controller = Robolectric.buildService(GameSpaceService::class.java)
            controller.create()
            controller.get().onStartCommand(Intent(action), 0, 1)
            ShadowLooper.idleMainLooper()
            controller.destroy()
            ShadowLooper.idleMainLooper()
        }
        ShadowSettings.setCanDrawOverlays(false)
    }

    @Test
    fun stopActionTearsTheServiceDown() {
        grantOverlay()
        val controller = Robolectric.buildService(GameSpaceService::class.java)
        controller.create()
        val service = controller.get()
        service.onStartCommand(Intent(GameSpaceService.ACTION_STOP), 0, 1)
        ShadowLooper.idleMainLooper()
        controller.destroy()
        ShadowSettings.setCanDrawOverlays(false)
    }

    @Test
    fun selectingAGameAndSavingAPlanWorksForEveryFpsChoice() {
        val prefs = context.getSharedPreferences(BoostPreferences.PER_GAME_STORE, Context.MODE_PRIVATE)
        for (fps in BoostPlan.FPS_VALUES) {
            for (scale in BoostPlan.SCALE_VALUES) {
                val plan = BoostPlan(fps = fps, scale = scale)
                BoostPlanStore.save(prefs, "com.example.game", plan)
                val loaded = BoostPlanStore.load(prefs, "com.example.game")
                assert(loaded.fps == fps) { "fps $fps came back as ${loaded.fps}" }
                assert(loaded.scale == scale) { "scale $scale came back as ${loaded.scale}" }
            }
        }
        BoostPlanStore.reset(prefs, "com.example.game")
        assert(BoostPlanStore.load(prefs, "com.example.game") == BoostPlan.DEFAULT)
    }

    @Test
    fun boostControllerRefusesAMalformedPackageWithoutTouchingAShell() {
        var report: BoostController.Report? = null
        BoostController.apply(context, "com.example.game; reboot", BoostPlan.DEFAULT) { report = it }
        val finished = requireNotNull(report)
        assert(!finished.anySuccess)
        assert(finished.steps.first().ok == false)
    }

    @Test
    fun restoreIsSafeWhenNothingWasEverApplied() {
        var report: BoostController.Report? = null
        BoostController.restore(context, "com.example.game") { report = it }
        // No Shizuku and no saved session: it must report, not throw.
        assert(report != null)
    }

    @Test
    fun backgroundAppListNeverIncludesTheSelectedGame() {
        val targets = BackgroundApps.stoppable(context, "com.facebook.katana")
        assert("com.facebook.katana" !in targets)
        assert(targets.none { it in BackgroundApps.NEVER_STOP })
    }

    @Test
    fun activityHandlesBeingRecreated() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { first ->
            first.pause().stop()
            val again = Robolectric.buildActivity(MainActivity::class.java).setup()
            assert(!again.get().isFinishing)
            again.pause().stop().destroy()
        }
    }

    @Test
    fun activityWithoutOverlayPermissionDoesNotTryToShowTheHud() {
        ShadowSettings.setCanDrawOverlays(false)
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            controller.pause().resume()
            ShadowLooper.idleMainLooper()
            assert(!controller.get().isFinishing)
        }
    }

    /**
     * The bubble must survive being resized, including at both ends of the range and when the
     * stored value is nonsense. Before this, a resize rebuilt nothing and the number could
     * overflow the circle.
     */
    @Test
    fun bubbleResizeSurvivesEveryScale() {
        grantOverlay()
        val prefs = context.getSharedPreferences(BoostPreferences.GAME_SPACE_STORE, Context.MODE_PRIVATE)
        for (scale in listOf(0.6f, 0.9f, 1.0f, 1.4f, 1.8f, 5f, -2f, Float.NaN)) {
            prefs.edit().putFloat(BoostPreferences.KEY_OVERLAY_SCALE, scale).apply()
            val controller = Robolectric.buildService(GameSpaceService::class.java)
            controller.create()
            controller.get().onStartCommand(Intent(GameSpaceService.ACTION_ENABLE_OVERLAY), 0, 1)
            ShadowLooper.idleMainLooper()
            controller.get().onStartCommand(Intent(GameSpaceService.ACTION_SYNC_SELECTION), 0, 1)
            ShadowLooper.idleMainLooper()
            controller.destroy()
            ShadowLooper.idleMainLooper()
        }
        prefs.edit().putFloat(BoostPreferences.KEY_OVERLAY_SCALE, 1f).apply()
        ShadowSettings.setCanDrawOverlays(false)
    }

    /** Tap-through is the "zero touch latency" mode; flipping it must rebuild, not crash. */
    @Test
    fun passThroughToggleRebuildsTheBubble() {
        grantOverlay()
        val prefs = context.getSharedPreferences(BoostPreferences.GAME_SPACE_STORE, Context.MODE_PRIVATE)
        val controller = Robolectric.buildService(GameSpaceService::class.java)
        controller.create()
        val service = controller.get()
        service.onStartCommand(Intent(GameSpaceService.ACTION_ENABLE_OVERLAY), 0, 1)
        ShadowLooper.idleMainLooper()
        repeat(4) {
            service.onStartCommand(Intent(GameSpaceService.ACTION_TOGGLE_PASSTHROUGH), 0, 1)
            ShadowLooper.idleMainLooper()
        }
        assertEquals(false, prefs.getBoolean(BoostPreferences.KEY_OVERLAY_PASSTHROUGH, false))
        controller.destroy()
        ShadowLooper.idleMainLooper()
        ShadowSettings.setCanDrawOverlays(false)
    }

    /** Every new boost stage has to round-trip through the per-game store. */
    @Test
    fun newBoostStagesRoundTrip() {
        val prefs = context.getSharedPreferences(BoostPreferences.PER_GAME_STORE, Context.MODE_PRIVATE)
        val pkg = "com.example.game"
        val plan = BoostPlan(
            fps = 120,
            scale = "0.8",
            disableAnimations = true,
            maxRefreshRate = true,
            disableWifiScan = true,
            compileGame = true,
            trimGameMemory = true,
        )
        BoostPlanStore.save(prefs, pkg, plan)
        val loaded = BoostPlanStore.load(prefs, pkg)
        assertEquals(true, loaded.disableAnimations)
        assertEquals(true, loaded.maxRefreshRate)
        assertEquals(true, loaded.disableWifiScan)
        assertEquals(true, loaded.compileGame)
        assertEquals(true, loaded.trimGameMemory)
        // Defaults must stay off so an existing install is not silently changed.
        val untouched = BoostPlanStore.load(prefs, "com.example.other")
        assertEquals(false, untouched.disableAnimations)
        assertEquals(false, untouched.compileGame)
    }
}
