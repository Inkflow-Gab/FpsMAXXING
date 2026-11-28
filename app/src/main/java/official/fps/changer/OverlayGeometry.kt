package official.fps.changer

import kotlin.math.roundToInt

/**
 * Position and size math for the floating HUD, kept out of the service so it can be tested
 * without a device.
 *
 * The bubble is a `Gravity.TOP or Gravity.START` window, so its params are absolute pixels
 * from the screen's top-left corner. The legal range on each axis is
 * `0 .. display - viewSize - margin`, never negative, so a clamp can never answer a value off
 * the display even when the bubble was resized after the position was saved.
 */
object OverlayGeometry {

    const val MIN_SCALE = BoostPreferences.OVERLAY_SCALE_MIN
    const val MAX_SCALE = BoostPreferences.OVERLAY_SCALE_MAX
    const val DEFAULT_SCALE = BoostPreferences.OVERLAY_SCALE_DEFAULT

    /** Base bubble edge in dp; the user's scale multiplies this. */
    const val BASE_BUBBLE_DP = 78

    data class Bounds(val maxX: Int, val maxY: Int) {
        fun clampX(x: Int): Int = x.coerceIn(0, maxX)
        fun clampY(y: Int): Int = y.coerceIn(0, maxY)
    }

    /** The slider's step; the scale is always a multiple of it. */
    const val SCALE_STEP = 0.1f

    /**
     * Clamps to the supported range and snaps to [SCALE_STEP].
     *
     * Snapping matters twice over: `Material Slider` throws if it is handed a value that is not
     * a multiple of its step, and repeated +/- would otherwise drift (0.7f is not exact in
     * binary, so ten taps of +0.1 do not reliably land on 1.0f).
     */
    fun clampScale(scale: Float): Float {
        if (scale.isNaN()) return DEFAULT_SCALE
        val snapped = (scale / SCALE_STEP).roundToInt() * SCALE_STEP
        return snapped.coerceIn(MIN_SCALE, MAX_SCALE)
    }

    fun bubbleSizePx(scale: Float, density: Float): Int =
        (BASE_BUBBLE_DP * clampScale(scale) * density).roundToInt()

    /** Exact text sizes for a given bubble edge, so the number always fits the circle. */
    data class BubbleType(val valueSp: Float, val unitSp: Float, val barWidthPx: Int, val dotPx: Int)

    fun bubbleType(sizePx: Int, density: Float): BubbleType {
        val edgeDp = sizePx / density
        val valueSp = (edgeDp * 0.34f).coerceIn(13f, 40f)
        val unitSp = (edgeDp * 0.12f).coerceIn(7f, 13f)
        val barWidth = (edgeDp * 0.62f * density).roundToInt().coerceAtLeast(18)
        val dot = (edgeDp * 0.08f * density).roundToInt().coerceIn(4, 12)
        return BubbleType(valueSp, unitSp, barWidth, dot)
    }

    fun bounds(
        displayWidth: Int,
        displayHeight: Int,
        viewWidth: Int,
        viewHeight: Int,
        marginPx: Int,
    ): Bounds = Bounds(
        maxX = (displayWidth - viewWidth - marginPx).coerceAtLeast(0),
        maxY = (displayHeight - viewHeight - marginPx).coerceAtLeast(0),
    )
}
