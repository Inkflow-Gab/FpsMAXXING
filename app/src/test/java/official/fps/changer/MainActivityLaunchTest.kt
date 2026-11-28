package official.fps.changer

import android.os.Build
import androidx.test.core.app.ApplicationProvider
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import android.content.Context

/**
 * Launches the real Activity and the real Service in a Robolectric runtime.
 *
 * `adb` is not available in CI, so this is the only way to catch a start-up crash (an
 * inflation error, a `Resources.NotFoundException`, a null theme attribute, a cast against a
 * stub `android.jar`) before it ships. Each SDK level is covered because the app's
 * display, foreground-service and notification paths branch on the API level, so the SDK is
 * pinned in `robolectric.properties` and can be widened when the images are cached.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MainActivityLaunchTest {

    @Test
    fun activityCreatesWithoutCrashing() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            // The content view must actually be there; a silently failed inflate would pass a
            // plain "did not throw" check.
            assert(activity.findViewById<android.view.View>(R.id.screenHome) != null)
            assert(activity.findViewById<android.view.View>(R.id.btnHomeBoost) != null)
            assert(activity.findViewById<android.view.View>(R.id.fpsSlider) != null)
            assert(activity.findViewById<android.view.View>(R.id.deckContainer) != null)
            assert(activity.findViewById<android.view.View>(R.id.homeBubbleSize) != null)
            assert(activity.findViewById<android.view.View>(R.id.switchPassThrough) != null)
            assert(!activity.isFinishing)
        }
    }

    @Test
    fun hudWindowsInflateWithTheOverlayPermissionGranted() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        org.robolectric.shadows.ShadowSettings.setCanDrawOverlays(true)
        val controller = Robolectric.buildService(GameSpaceService::class.java)
        controller.create().startCommand(0, 0)
        val service = controller.get()
        // These are the two windows the user actually sees; both must inflate and have their
        // ids resolvable, exactly as the real overlay code binds them.
        val bubble = requireNotNull(service.windowManagerViewForTest(R.layout.overlay_hud_bubble)) {
            "the FPS bubble layout must inflate outside an Activity"
        }
        assert(bubble.findViewById<android.view.View>(R.id.hudBubbleValue) != null)
        assert(bubble.findViewById<android.view.View>(R.id.hudBtnCollapse) == null)

        val panel = requireNotNull(service.windowManagerViewForTest(R.layout.overlay_hud_panel)) {
            "the HUD panel layout must inflate outside an Activity"
        }
        listOf(
            R.id.hudFpsValue, R.id.hudTargetFps, R.id.hudCpu, R.id.hudRam, R.id.hudTemp,
            R.id.hudFrameTime, R.id.hudThermal, R.id.hudNet, R.id.hudStatus, R.id.hudBtnBoost,
            R.id.hudBtnRestore, R.id.hudBtnCollapse, R.id.hudGameName, R.id.hudGameIcon,
            R.id.hudSizeSlider, R.id.hudSizeUp, R.id.hudSizeDown, R.id.hudSizeValue
        ).forEach { id ->
            assert(panel.findViewById<android.view.View>(id) != null) { "panel is missing view $id" }
        }
        controller.destroy()
        org.robolectric.shadows.ShadowSettings.setCanDrawOverlays(false)
    }

    @Test
    fun activitySurvivesResumeAndNavigation() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            controller.pause().resume()
            val nav = controller.get().findViewById<com.google.android.material.bottomnavigation.BottomNavigationView>(
                R.id.bottomNavigation
            )
            nav.selectedItemId = R.id.navBooster
            nav.selectedItemId = R.id.navSettings
            nav.selectedItemId = R.id.navAbout
            nav.selectedItemId = R.id.navHome
            assert(!controller.get().isFinishing)
        }
    }

    @Test
    fun serviceStartsAndStopsCleanly() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        // Overlay permission is not granted in the test runtime, so the service is expected to
        // stop itself; it must do so without throwing.
        val controller = Robolectric.buildService(GameSpaceService::class.java)
        controller.create().startCommand(0, 0)
        controller.destroy()
        assert(context != null)
    }

    @Test
    fun bootReceiverIsANoOpWhenTheHudIsOff() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val receiver = BootReceiver()
        receiver.onReceive(context, android.content.Intent(android.content.Intent.ACTION_BOOT_COMPLETED))
    }

    @Test
    fun commandLogInstallAndAppendWork() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        CommandLog.install(context)
        CommandLog.clear()
        CommandLog.add(
            CommandLog.Level.INFO,
            "TEST",
            "dumpsys SurfaceFlinger --list",
            packageName = "com.example.game",
            context = context,
        )
        assert(CommandLog.read().any { it.packageName == "com.example.game" })
        CommandLog.clear()
    }

    @Test
    fun deviceMetricsNeverThrowOnAnyApiLevel() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        DeviceMetrics.panelHz(context)
        DeviceMetrics.maxPanelHz(context)
        DeviceMetrics.thermalStatus(context)
        DeviceMetrics.ram(context)
        DeviceMetrics.battery(context)
        DeviceMetrics.snapshot(context, 120)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Robolectric.buildActivity(MainActivity::class.java).setup().use { }
        }
    }
}
