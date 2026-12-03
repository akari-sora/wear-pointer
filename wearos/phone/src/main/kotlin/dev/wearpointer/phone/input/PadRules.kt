package dev.wearpointer.phone.input

/** Rules the pad and the main screen apply, kept here so they can be unit-tested. */
object PadRules {
    /**
     * A two-finger touch is a right click only as a quick, still tap: no finger
     * travelled beyond [slopPx], and it lasted less than [holdMs]. A two-finger
     * swipe or a long two-finger hold does nothing, so it cannot open the
     * host's context menu by accident.
     */
    fun twoFingerIsRightClick(maxTravelPx: Float, slopPx: Float, durationMs: Long, holdMs: Long): Boolean =
        maxTravelPx <= slopPx && durationMs < holdMs

    /**
     * The pad's height in a stacked screen: what the window leaves after the
     * fixed parts ([fixedPx]: header, dock, buttons), but never less than
     * [minPadPx]. When the minimum wins, the screen scrolls instead of squeezing
     * the pad to nothing (a short resizable window, large fonts).
     */
    fun padHeight(viewportPx: Int, fixedPx: Int, minPadPx: Int): Int =
        maxOf(minPadPx, viewportPx - fixedPx)
}
