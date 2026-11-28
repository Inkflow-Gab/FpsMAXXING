package official.fps.changer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SurfaceFlingerFpsMonitorTest {
    @Test
    fun parsesRecentSurfaceFlingerPresentTimestamps() {
        val start = 10_000_000_000L
        val frameStep = 16_666_667L
        val dump = buildString {
            appendLine("16666667") // Refresh period header; not a frame timestamp.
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
}
