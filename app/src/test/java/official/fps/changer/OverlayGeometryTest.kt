package official.fps.changer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.roundToInt

class OverlayGeometryTest {

    @Test
    fun scaleIsClampedToTheSupportedRangeAndSnappedToTheStep() {
        assertEquals(OverlayGeometry.MIN_SCALE, OverlayGeometry.clampScale(0.1f), 0.001f)
        assertEquals(OverlayGeometry.MAX_SCALE, OverlayGeometry.clampScale(9f), 0.001f)
        // A value between two steps snaps to the nearer one; the slider would reject it
        // otherwise.
        assertEquals(1.3f, OverlayGeometry.clampScale(1.25f), 0.001f)
        assertEquals(1.2f, OverlayGeometry.clampScale(1.24f), 0.001f)
        assertEquals(1.4f, OverlayGeometry.clampScale(1.4f), 0.001f)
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

    /**
     * The + button adds one step to the *stored* value. Because clampScale snaps, ten taps up
     * from 0.6 land on exactly 1.6 rather than a value a few ULPs off, which is what used to
     * make the Material Slider throw when it was handed the result.
     */
    @Test
    fun repeatedStepsLandExactlyOnTheGrid() {
        var scale = 0.6f
        repeat(10) { scale = OverlayGeometry.clampScale(scale + OverlayGeometry.SCALE_STEP) }
        assertEquals(1.6f, scale, 0.0001f)
        repeat(20) { scale = OverlayGeometry.clampScale(scale + OverlayGeometry.SCALE_STEP) }
        assertEquals(OverlayGeometry.MAX_SCALE, scale, 0.0001f)
        repeat(30) { scale = OverlayGeometry.clampScale(scale - OverlayGeometry.SCALE_STEP) }
        assertEquals(OverlayGeometry.MIN_SCALE, scale, 0.0001f)
    }

    @Test
    fun clampedScaleIsAlwaysOnTheSliderGrid() {
        for (raw in listOf(0.6f, 0.63f, 0.777f, 1.234f, 1.799f, 1.8f, 99f, -99f)) {
            val scale = OverlayGeometry.clampScale(raw)
            val steps = scale / OverlayGeometry.SCALE_STEP
            assertTrue("$raw -> $scale is off grid", abs(steps - steps.toInt()) < 0.001f)
        }
    }
}
