package official.fps.changer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SurfaceFlingerFpsMonitorTest {
    @Test
    fun parsesRecentSurfaceFlingerPresentTimestamps() {
        val start = 10_000_000_000L
        val frameStep = 16_666_667L
        val dump = buildString {
            appendLine("16666667") // refresh-period header, not a frame timestamp
            repeat(13) { index ->
                val timestamp = start + index * frameStep
                appendLine("${timestamp - 2_000_000L} $timestamp ${timestamp - 1_000_000L}")
            }
        }

        val fps = SurfaceFlingerFpsMonitor.parseLatencyDump(
            dump,
            nowNanos = start + 12 * frameStep + 20_000_000L
        )

        assertEquals(60, fps)
    }

    @Test
    fun ignoresZeroAndStaleFrameTimestamps() {
        val start = 1_000_000_000L
        val freshEnough = buildString {
            appendLine("16666667")
            repeat(8) { index ->
                val timestamp = start + index * 16_666_667L
                appendLine("0 $timestamp 0")
            }
        }
        val now = start + 7 * 16_666_667L + 100_000_000L

        assertTrue(SurfaceFlingerFpsMonitor.parseLatencyDump(freshEnough, now) != null)
        assertNull(SurfaceFlingerFpsMonitor.parseLatencyDump(freshEnough, now + 3_000_000_000L))
    }

    @Test
    fun prefersGameSurfaceAndRejectsSimilarPackageNames() {
        val packageName = "com.example.game"
        val layers = """
            BufferQueueLayer{com.example.game2/.MainActivity#21}
            SurfaceView[com.example.game/com.unity3d.player.UnityPlayerActivity](BLAST)#35
            SurfaceView[com.example.game.extra/.OtherActivity](BLAST)#36
            com.example.game/Window#1
        """.trimIndent()

        val candidates = SurfaceFlingerFpsMonitor.candidateLayers(layers, packageName)

        assertEquals(2, candidates.size)
        assertTrue(candidates.first().contains("SurfaceView"))
        assertTrue(candidates.last().contains("Window"))
    }

    @Test
    fun rejectsMalformedPackageNameBeforeLayerLookup() {
        assertTrue(SurfaceFlingerFpsMonitor.candidateLayers("anything", "com.example.game; reboot").isEmpty())
    }

    @Test
    fun parsesTimestatsAverageForTheGameLayer() {
        val dump = """
            layerName = com.other.app
            averageFPS = 30.0
            presentToPresent histogram is as below:
            33ms=40 50ms=3
            layerName = com.example.game
            averageFPS = 118.4
            presentToPresent histogram is as below:
            8ms=120 9ms=14
        """.trimIndent()

        val block = SurfaceFlingerFpsMonitor.timestatsLayerBlock(dump, "com.example.game")
        assertEquals(118, SurfaceFlingerFpsMonitor.parseTimestatsFps(block ?: dump))
    }

    @Test
    fun timestatsWithoutLayerBlocksFallsBackToGlobalAverage() {
        val dump = """
            averageFPS = 59.7
            presentToPresent histogram is as below:
            16ms=180
        """.trimIndent()

        assertNull(SurfaceFlingerFpsMonitor.timestatsLayerBlock(dump, "com.example.game"))
        assertEquals(60, SurfaceFlingerFpsMonitor.parseTimestatsFps(dump))
    }

    @Test
    fun panelClampNeverInventsAMaximum() {
        assertEquals(120, SurfaceFlingerFpsMonitor.clampToPanel(240, 120))
        assertEquals(90, SurfaceFlingerFpsMonitor.clampToPanel(90, 120))
        assertEquals(240, SurfaceFlingerFpsMonitor.clampToPanel(240, 0))
    }

    @Test
    fun validatesPackageNamesBeforeTheyReachAShell() {
        assertTrue(BoostController.isValidPackageName("com.mobile.legends"))
        assertTrue(BoostController.isValidPackageName("com.roblox.client"))
        assertFalse(BoostController.isValidPackageName(""))
        assertFalse(BoostController.isValidPackageName("com.mobile.legends; am force-stop com.other"))
        assertFalse(BoostController.isValidPackageName("com.mobile.legends --user 0"))
        assertFalse(BoostController.isValidPackageName("nodots"))
    }

    @Test
    fun backgroundKillListNeverContainsProtectedPackages() {
        val protectedPackages = BackgroundApps.NEVER_STOP + "com.mobile.legends"
        val overlapping = BackgroundApps.CANDIDATES.filter { it in protectedPackages }
        assertTrue("protected: $overlapping", overlapping.isEmpty())
    }

    @Test
    fun planRoundTripsThroughPreferencesKeyedByPackage() {
        val prefs = FakePreferences()
        val plan = BoostPlan(
            fps = 144,
            scale = "0.8",
            gameMode = true,
            preferPerformance = false,
            doNotDisturb = true,
            stopBackgroundApps = true,
            freezeBackgroundApps = false,
            cloudflareDns = true,
            keepCpuAwake = true,
            prioritizeGame = true,
        )
        BoostPlanStore.save(prefs, "com.example.game", plan)

        val loaded = BoostPlanStore.load(prefs, "com.example.game")
        assertEquals(plan, loaded)

        // A second package must not inherit the first package's plan.
        assertEquals(BoostPlan.DEFAULT, BoostPlanStore.load(prefs, "com.example.other"))

        BoostPlanStore.reset(prefs, "com.example.game")
        assertEquals(BoostPlan.DEFAULT, BoostPlanStore.load(prefs, "com.example.game"))
    }

    @Test
    fun unknownFpsValuesSnapToTheNearestSupportedTarget() {
        val prefs = FakePreferences()
        prefs.edit().putInt(BoostPreferences.fpsKey("com.example.game"), 137).apply()
        val loaded = BoostPlanStore.load(prefs, "com.example.game")
        assertEquals(144, loaded.fps)
    }
}
