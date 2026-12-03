package dev.wearpointer.phone.input

/**
 * Volume keys as mouse buttons while the app is in front and linked.
 *
 * Volume Up is the left button: a short press clicks, a press held for
 * [holdToDragMs] presses the button down (drag) until the key comes up.
 * Volume Down is a right click. A key press is either fully ours (down,
 * repeats and up are all consumed) or fully the system's, decided at the first
 * down, so the volume panel never sees half a press.
 *
 * Times are `SystemClock.elapsedRealtimeNanos()`, the clock `PointerRuntime`
 * stamps clicks with. The activity owns the hold timer: [Sink.scheduleHold]
 * asks it to call [onHoldElapsed] after the delay.
 */
class VolumeKeyClicker(
    private val sink: Sink,
    private val holdToDragMs: Long,
) {
    interface Sink {
        fun leftClick(downNs: Long)
        fun rightClick()
        fun dragDown(downNs: Long)
        fun dragUp(upNs: Long)
        fun scheduleHold(delayMs: Long)
        fun cancelHold()
    }

    enum class Key { LEFT, RIGHT }

    private var leftDownNs: Long? = null
    private var dragging = false
    private var rightOwned = false

    val isDragging: Boolean get() = dragging

    /**
     * @param active the setting is on and a link is up; checked only on the
     * first down of a press.
     * @return true when the event is consumed.
     */
    fun onKeyDown(key: Key, repeatCount: Int, eventNs: Long, active: Boolean): Boolean = when (key) {
        Key.LEFT -> {
            if (repeatCount > 0 || leftDownNs != null) {
                leftDownNs != null
            } else if (!active) {
                false
            } else {
                leftDownNs = eventNs
                sink.scheduleHold(holdToDragMs)
                true
            }
        }
        Key.RIGHT -> {
            if (repeatCount > 0 || rightOwned) {
                rightOwned
            } else if (!active) {
                false
            } else {
                rightOwned = true
                sink.rightClick()
                true
            }
        }
    }

    /** The hold timer fired: the left key is still down, so start a drag. */
    fun onHoldElapsed() {
        val down = leftDownNs ?: return
        if (dragging) return
        dragging = true
        sink.dragDown(down)
    }

    /**
     * @param canceled the system cancelled the press (`KeyEvent.FLAG_CANCELED`,
     * for example when focus moves away): a press that has not become a drag
     * yet does not click. A drag already under way is still released.
     * @return true when the event is consumed.
     */
    fun onKeyUp(key: Key, eventNs: Long, canceled: Boolean = false): Boolean = when (key) {
        Key.LEFT -> {
            val down = leftDownNs
            if (down == null) {
                false
            } else {
                sink.cancelHold()
                if (dragging) {
                    dragging = false
                    sink.dragUp(eventNs)
                } else if (!canceled) {
                    sink.leftClick(down)
                }
                leftDownNs = null
                true
            }
        }
        Key.RIGHT -> {
            val owned = rightOwned
            rightOwned = false
            owned
        }
    }

    /**
     * The activity lost the keys (paused, window lost focus): the matching up
     * may never come, so release a held drag now and forget the press.
     */
    fun reset(nowNs: Long) {
        sink.cancelHold()
        if (dragging) sink.dragUp(nowNs)
        dragging = false
        leftDownNs = null
        rightOwned = false
    }
}
