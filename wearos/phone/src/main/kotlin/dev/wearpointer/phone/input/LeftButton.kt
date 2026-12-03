package dev.wearpointer.phone.input

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * One owner for the left mouse button.
 *
 * The pad, the volume keys and the accessibility actions can all press it.
 * Whoever pressed it is the only one that can release it, and nobody clicks
 * while it is held. Without this, a pad tap during a volume-key drag sent a
 * button-up the volume key still owned (BT HID), or left the desktop's drag
 * flag set after the up (BLE APP).
 *
 * Calls come from the main thread (touch, key and accessibility events).
 */
class LeftButton(private val sink: Sink) {
    interface Sink {
        fun click(downNs: Long)
        fun press(downNs: Long)
        fun release(upNs: Long)
    }

    enum class Source { PAD, VOLUME_KEY, ACCESSIBILITY }

    private val holderState = MutableStateFlow<Source?>(null)

    /**
     * The source holding the button down, or null when it is up. Observable, so a
     * screen that comes back (Settings and back, a rotation) shows and releases a
     * hold that started before it was created.
     */
    val holderFlow: StateFlow<Source?> = holderState.asStateFlow()

    /** The source holding the button down, or null when it is up. */
    var holder: Source?
        get() = holderState.value
        private set(value) {
            holderState.value = value
        }

    /**
     * The accessibility hold action: releases the button if [source] holds it,
     * otherwise presses it for [source]. False when another source holds it.
     */
    fun toggle(source: Source, nowNs: Long): Boolean =
        if (holder == source) release(source, nowNs) else press(source, nowNs)

    /** A left click. Refused (false) while any source holds the button. */
    fun click(downNs: Long): Boolean {
        if (holder != null) return false
        sink.click(downNs)
        return true
    }

    /** Presses the button for [source]. Refused (false) while any source holds it. */
    fun press(source: Source, downNs: Long): Boolean {
        if (holder != null) return false
        holder = source
        sink.press(downNs)
        return true
    }

    /** Releases the button if [source] holds it; anything else is ignored (false). */
    fun release(source: Source, upNs: Long): Boolean {
        if (holder != source) return false
        holder = null
        sink.release(upNs)
        return true
    }

    /** Stop: release whoever holds the button, so the host does not keep it down. */
    fun releaseAny(upNs: Long) {
        if (holder == null) return
        holder = null
        sink.release(upNs)
    }

    /** The link is already gone: forget the holder without sending anything. */
    fun forget() {
        holder = null
    }
}
