package dev.wearpointer.phone

import dev.wearpointer.phone.input.LeftButton
import dev.wearpointer.phone.input.LeftButton.Source
import dev.wearpointer.phone.input.VolumeKeyClicker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LeftButtonTest {
    private val wire = mutableListOf<String>()
    private val button = LeftButton(
        object : LeftButton.Sink {
            override fun click(downNs: Long) { wire += "click@$downNs" }
            override fun press(downNs: Long) { wire += "down@$downNs" }
            override fun release(upNs: Long) { wire += "up@$upNs" }
        },
    )

    @Test
    fun aVolumeKeyDragBlocksPadClicksAndPadDragsAndOnlyTheKeyReleasesIt() {
        assertTrue(button.press(Source.VOLUME_KEY, 1))
        // The finding: a pad tap during the key's drag sent an up the key still owned.
        assertFalse(button.click(2))
        assertFalse(button.press(Source.PAD, 3))
        assertFalse(button.release(Source.PAD, 4))
        assertEquals(Source.VOLUME_KEY, button.holder)
        assertTrue(button.release(Source.VOLUME_KEY, 5))
        assertNull(button.holder)
        // Free again: the pad clicks normally.
        assertTrue(button.click(6))
        assertEquals(listOf("down@1", "up@5", "click@6"), wire)
    }

    @Test
    fun aPadDragBlocksTheVolumeKeyTheSameWay() {
        assertTrue(button.press(Source.PAD, 1))
        assertFalse(button.click(2))
        assertFalse(button.press(Source.VOLUME_KEY, 3))
        assertFalse(button.release(Source.VOLUME_KEY, 4))
        assertTrue(button.release(Source.PAD, 5))
        assertEquals(listOf("down@1", "up@5"), wire)
    }

    @Test
    fun everyDownGetsExactlyOneUpWhateverTheInterleaving() {
        // Pad holds, the key and accessibility try everything, then the pad lets go.
        button.press(Source.PAD, 1)
        button.press(Source.ACCESSIBILITY, 2)
        button.release(Source.ACCESSIBILITY, 3)
        button.click(4)
        button.release(Source.PAD, 5)
        button.release(Source.PAD, 6)
        assertEquals(listOf("down@1", "up@5"), wire)
    }

    @Test
    fun stopReleasesWhoeverHoldsItAndForgetSendsNothing() {
        button.press(Source.ACCESSIBILITY, 1)
        button.releaseAny(2)
        assertNull(button.holder)
        button.releaseAny(3)
        button.press(Source.PAD, 4)
        button.forget()
        assertNull(button.holder)
        assertEquals(listOf("down@1", "up@2", "down@4"), wire)
    }

    @Test
    fun theVolumeKeyClickerGoesThroughTheOwner() {
        // MainActivity wires VolumeKeyClicker's sink to the owner, as here.
        val keys = VolumeKeyClicker(
            object : VolumeKeyClicker.Sink {
                override fun leftClick(downNs: Long) { button.click(downNs) }
                override fun rightClick() { wire += "right" }
                override fun dragDown(downNs: Long) { button.press(Source.VOLUME_KEY, downNs) }
                override fun dragUp(upNs: Long) { button.release(Source.VOLUME_KEY, upNs) }
                override fun scheduleHold(delayMs: Long) = Unit
                override fun cancelHold() = Unit
            },
            holdToDragMs = 350,
        )
        // The pad drags; a volume key press held long enough cannot take the button,
        // and its key-up does not release the pad's drag.
        button.press(Source.PAD, 1)
        keys.onKeyDown(VolumeKeyClicker.Key.LEFT, 0, 2, active = true)
        keys.onHoldElapsed()
        keys.onKeyUp(VolumeKeyClicker.Key.LEFT, 3)
        assertEquals(Source.PAD, button.holder)
        button.release(Source.PAD, 4)
        assertEquals(listOf("down@1", "up@4"), wire)
    }

    @Test
    fun anAccessibilityHoldOutlivesThePadThatStartedIt() {
        // The finding: hold through the accessibility action, open Settings, come back.
        // The pad is created again; only the process-wide owner remembers the hold.
        assertTrue(button.toggle(Source.ACCESSIBILITY, 1))
        assertEquals(Source.ACCESSIBILITY, button.holderFlow.value)
        // The new pad reads the hold from the owner, so its action releases it.
        val newPadSeesHold = button.holderFlow.value == Source.ACCESSIBILITY
        assertTrue(newPadSeesHold)
        assertTrue(button.toggle(Source.ACCESSIBILITY, 2))
        assertNull(button.holderFlow.value)
        // And left clicks work again.
        assertTrue(button.click(3))
        assertEquals(listOf("down@1", "up@2", "click@3"), wire)
    }

    @Test
    fun theAccessibilityToggleDoesNotTakeAButtonAnotherSourceHolds() {
        assertTrue(button.press(Source.VOLUME_KEY, 1))
        assertFalse(button.toggle(Source.ACCESSIBILITY, 2))
        assertEquals(Source.VOLUME_KEY, button.holderFlow.value)
        assertEquals(listOf("down@1"), wire)
    }
}
