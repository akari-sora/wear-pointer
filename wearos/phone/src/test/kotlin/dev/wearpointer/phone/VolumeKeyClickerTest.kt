package dev.wearpointer.phone

import dev.wearpointer.phone.input.VolumeKeyClicker
import dev.wearpointer.phone.input.VolumeKeyClicker.Key
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VolumeKeyClickerTest {
    private class Recorder : VolumeKeyClicker.Sink {
        val events = mutableListOf<String>()
        override fun leftClick(downNs: Long) { events += "click@$downNs" }
        override fun rightClick() { events += "right" }
        override fun dragDown(downNs: Long) { events += "dragDown@$downNs" }
        override fun dragUp(upNs: Long) { events += "dragUp@$upNs" }
        override fun scheduleHold(delayMs: Long) { events += "schedule($delayMs)" }
        override fun cancelHold() { events += "cancel" }
    }

    private val sink = Recorder()
    private val keys = VolumeKeyClicker(sink, holdToDragMs = 350)

    @Test
    fun shortPressClicksWithTheDownTime() {
        assertTrue(keys.onKeyDown(Key.LEFT, repeatCount = 0, eventNs = 1_000, active = true))
        assertTrue(keys.onKeyUp(Key.LEFT, eventNs = 2_000))
        assertEquals(listOf("schedule(350)", "cancel", "click@1000"), sink.events)
    }

    @Test
    fun holdDragsUntilTheKeyComesUpAndRepeatsAreSwallowed() {
        assertTrue(keys.onKeyDown(Key.LEFT, 0, 1_000, active = true))
        keys.onHoldElapsed()
        assertTrue(keys.isDragging)
        assertTrue(keys.onKeyDown(Key.LEFT, repeatCount = 1, eventNs = 600_000_000, active = true))
        assertTrue(keys.onKeyDown(Key.LEFT, repeatCount = 2, eventNs = 650_000_000, active = false))
        assertTrue(keys.onKeyUp(Key.LEFT, 900_000_000))
        assertFalse(keys.isDragging)
        assertEquals(listOf("schedule(350)", "dragDown@1000", "cancel", "dragUp@900000000"), sink.events)
    }

    @Test
    fun inactiveKeysBelongToTheSystemForTheWholePress() {
        assertFalse(keys.onKeyDown(Key.LEFT, 0, 1_000, active = false))
        // The link comes up mid-press: the repeat and the up stay the system's.
        assertFalse(keys.onKeyDown(Key.LEFT, 1, 2_000, active = true))
        assertFalse(keys.onKeyUp(Key.LEFT, 3_000))
        assertFalse(keys.onKeyDown(Key.RIGHT, 0, 1_000, active = false))
        assertFalse(keys.onKeyUp(Key.RIGHT, 3_000))
        keys.onHoldElapsed()
        assertEquals(emptyList<String>(), sink.events)
    }

    @Test
    fun activeAtTheFirstDownKeepsThePressEvenIfTheLinkDrops() {
        assertTrue(keys.onKeyDown(Key.LEFT, 0, 1_000, active = true))
        assertTrue(keys.onKeyDown(Key.LEFT, 1, 2_000, active = false))
        assertTrue(keys.onKeyUp(Key.LEFT, 3_000))
        assertEquals(listOf("schedule(350)", "cancel", "click@1000"), sink.events)
    }

    @Test
    fun volumeDownRightClicksOncePerPress() {
        assertTrue(keys.onKeyDown(Key.RIGHT, 0, 1_000, active = true))
        assertTrue(keys.onKeyDown(Key.RIGHT, 1, 2_000, active = true))
        assertTrue(keys.onKeyUp(Key.RIGHT, 3_000))
        assertFalse(keys.onKeyUp(Key.RIGHT, 4_000))
        assertEquals(listOf("right"), sink.events)
    }

    @Test
    fun resetReleasesAHeldDragAndForgetsThePress() {
        keys.onKeyDown(Key.LEFT, 0, 1_000, active = true)
        keys.onHoldElapsed()
        keys.reset(nowNs = 5_000)
        assertFalse(keys.isDragging)
        // The up that arrives after a reset is no longer ours.
        assertFalse(keys.onKeyUp(Key.LEFT, 6_000))
        assertEquals(listOf("schedule(350)", "dragDown@1000", "cancel", "dragUp@5000"), sink.events)
    }

    @Test
    fun aCanceledPressBeforeTheHoldDoesNotClick() {
        // FLAG_CANCELED, for example when focus moves away mid-press.
        assertTrue(keys.onKeyDown(Key.LEFT, 0, 1_000, active = true))
        assertTrue(keys.onKeyUp(Key.LEFT, 2_000, canceled = true))
        keys.onHoldElapsed()
        assertEquals(listOf("schedule(350)", "cancel"), sink.events)
    }

    @Test
    fun aCanceledPressAfterTheDragStartedStillReleasesIt() {
        keys.onKeyDown(Key.LEFT, 0, 1_000, active = true)
        keys.onHoldElapsed()
        assertTrue(keys.onKeyUp(Key.LEFT, 2_000, canceled = true))
        assertFalse(keys.isDragging)
        assertEquals(listOf("schedule(350)", "dragDown@1000", "cancel", "dragUp@2000"), sink.events)
    }

    @Test
    fun aLateHoldTimerAfterTheKeyCameUpDoesNothing() {
        keys.onKeyDown(Key.LEFT, 0, 1_000, active = true)
        keys.onKeyUp(Key.LEFT, 2_000)
        keys.onHoldElapsed()
        assertEquals(listOf("schedule(350)", "cancel", "click@1000"), sink.events)
    }
}
