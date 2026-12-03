package dev.wearpointer.phone.input

/**
 * The scroll strip stands in for the watch bezel.
 *
 * `PointerRuntime.scrollBy` takes the watch's rotary pixels: about [NOTCH_PX]
 * per bezel notch, positive for a clockwise turn, which scrolls a page down
 * (see `HidMotionEngine.handleScroll`). On the strip a finger moving up scrolls
 * the page down, as on any touchscreen, and [NOTCH_TRAVEL_DP] of travel is one
 * notch.
 */
object ScrollScale {
    const val NOTCH_PX = 136f
    const val NOTCH_TRAVEL_DP = 18f

    /** Rotary pixels for a vertical finger movement of [dyPx] screen pixels. */
    fun bezelPixels(dyPx: Float, density: Float): Float {
        if (density <= 0f) return 0f
        return -dyPx / (NOTCH_TRAVEL_DP * density) * NOTCH_PX
    }
}

/** Counts the notch boundaries a stream of rotary pixels crosses, for one haptic tick each. */
class NotchCounter(private val notchPx: Float = ScrollScale.NOTCH_PX) {
    private var accum = 0f

    /** Adds [px] and returns how many whole notches it completed, in either direction. */
    fun add(px: Float): Int {
        accum += px
        var ticks = 0
        while (accum >= notchPx) {
            accum -= notchPx
            ticks++
        }
        while (accum <= -notchPx) {
            accum += notchPx
            ticks++
        }
        return ticks
    }

    fun reset() {
        accum = 0f
    }
}
