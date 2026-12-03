package dev.wearpointer.phone.input

/** An edge of the screen as the user sees it now. */
enum class ScreenEdge { TOP, LEFT, BOTTOM, RIGHT }

/**
 * Which physical edge aims.
 *
 * `AimTracker` (shared with the watch) takes the device's +Y axis as the
 * pointing direction: the top edge in the device's natural orientation. That
 * edge stays the same physical edge when the screen rotates, so the app has to
 * tell the user where it is now. Tablets often have a landscape natural
 * orientation, so "top of the phone" is not a safe description.
 */
object AimEdge {
    /**
     * [rotation] is `Display.getRotation()` (`Surface.ROTATION_0` .. `ROTATION_270`,
     * that is 0..3). Rotation 90 means the device was turned 90° counter-clockwise,
     * which puts its natural top edge on the left of the upright picture.
     */
    fun forRotation(rotation: Int): ScreenEdge = when (rotation and 3) {
        0 -> ScreenEdge.TOP
        1 -> ScreenEdge.LEFT
        2 -> ScreenEdge.BOTTOM
        else -> ScreenEdge.RIGHT
    }
}
