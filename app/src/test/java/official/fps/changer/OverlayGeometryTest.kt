package official.fps.changer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.roundToInt

class OverlayGeometryTest {

    @Test
    fun scaleIsClampedToTheSupportedRange() {
        assertEquals(OverlayGeometry.MIN_SCALE, OverlayGeometry.clampScale(0.1f), 0.001f)
        assertEquals(OverlayGeometry.MAX_SCALE, OverlayGeometry.clampScale(9f), 0.001f)
        assertEquals(1.25f, OverlayGeometry.clampScale(1.25f), 0.001f)
        assertEquals(OverlayGeometry.DEFAULT_SCALE, OverlayGeometry.clampScale(Float.NaN), 0.001f)
    }

    @Test
    fun bubbleGrowsWithTheScale() {
        val small = OverlayGeometry.bubbleSizePx(0.6f, 2.75f)
        val normal = OverlayGeometry.bubbleSizePx(1.0f, 2.75f)
        val large = OverlayGeometry.bubbleSizePx(1.8f, 2.75f)
        assertTrue(small < normal && normal < large)
        assertEquals((78 * 2.75f).roundToInt(), normal)
    }

    @Test
    fun textScalesWithTheBubbleSoTheNumberNeverOverflows() {
        val small = OverlayGeometry.bubbleType(OverlayGeometry.bubbleSizePx(0.6f, 2.75f), 2.75f)
        val large = OverlayGeometry.bubbleType(OverlayGeometry.bubbleSizePx(1.8f, 2.75f), 2.75f)
        assertTrue(small.valueSp < large.valueSp)
        assertTrue(small.barWidthPx < large.barWidthPx)
        // "240" at the largest scale must still fit inside the circle.
        assertTrue(large.valueSp <= 40f)
    }

    @Test
    fun aResizedBubbleIsClampedInsideTheDisplay() {
        // Position saved while the bubble was small, then the user made it large.
        val bounds = OverlayGeometry.bounds(
            displayWidth = 1080,
            displayHeight = 2400,
            viewWidth = 360,   // 1.8x bubble
            viewHeight = 360,
            marginPx = 16,
        )
        assertEquals(704, bounds.clampX(9999))
        assertEquals(0, bounds.clampX(-40))
        assertEquals(2024, bounds.clampY(9999))
        assertTrue(bounds.maxX >= 0 && bounds.maxY >= 0)
    }

    @Test
    fun aBubbleLargerThanTheDisplayLeavesZeroTravelInsteadOfNegativeBounds() {
        val bounds = OverlayGeometry.bounds(300, 300, 500, 500, 10)
        assertEquals(0, bounds.maxX)
        assertEquals(0, bounds.maxY)
        assertEquals(0, bounds.clampX(120))
    }

    @Test
    fun typeStaysReadableAtEveryScale() {
        for (scale in listOf(0.6f, 0.8f, 1.0f, 1.2f, 1.5f, 1.8f)) {
            val size = OverlayGeometry.bubbleSizePx(scale, 3.0f)
            val type = OverlayGeometry.bubbleType(size, 3.0f)
            assertTrue("valueSp at $scale", type.valueSp in 13f..40f)
            assertTrue("unitSp at $scale", type.unitSp in 7f..13f)
            assertTrue("bar at $scale", type.barWidthPx > 0)
            assertTrue("dot at $scale", type.dotPx in 4..12)
            assertTrue(abs(type.valueSp / type.unitSp) > 1f)
        }
    }
}
