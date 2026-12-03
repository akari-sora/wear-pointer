package dev.wearpointer.phone.input

/**
 * Finger travel on this screen in millimetres. The desktop's touchpad
 * acceleration (6–45 px/mm, see README) is tuned in millimetres, so a phone
 * and a watch move the cursor alike for the same finger speed.
 *
 * Uses the panel's physical density (`DisplayMetrics.xdpi` / `ydpi`). Some
 * devices report a placeholder there, so a value outside [MIN_DPI]..[MAX_DPI],
 * or more than [MAX_RATIO] away from the logical density, falls back to
 * `densityDpi`.
 */
class TouchUnits(xdpi: Float, ydpi: Float, densityDpi: Int) {
    val mmPerPxX: Float = MM_PER_INCH / pick(xdpi, densityDpi)
    val mmPerPxY: Float = MM_PER_INCH / pick(ydpi, densityDpi)

    fun mmX(px: Float): Float = px * mmPerPxX

    fun mmY(px: Float): Float = px * mmPerPxY

    companion object {
        const val MM_PER_INCH = 25.4f
        const val MIN_DPI = 72f
        const val MAX_DPI = 1200f
        const val MAX_RATIO = 1.6f

        /** The density to trust for one axis: the physical one when it is plausible. */
        fun pick(physical: Float, logicalDpi: Int): Float {
            val logical = logicalDpi.toFloat().coerceIn(MIN_DPI, MAX_DPI)
            if (!physical.isFinite() || physical < MIN_DPI || physical > MAX_DPI) return logical
            val ratio = physical / logical
            return if (ratio > MAX_RATIO || ratio < 1f / MAX_RATIO) logical else physical
        }
    }
}
