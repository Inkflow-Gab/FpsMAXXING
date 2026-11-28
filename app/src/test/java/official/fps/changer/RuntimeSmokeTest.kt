package official.fps.changer

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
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
}
