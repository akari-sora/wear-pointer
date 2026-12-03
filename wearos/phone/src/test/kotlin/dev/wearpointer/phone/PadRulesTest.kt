package dev.wearpointer.phone

import dev.wearpointer.phone.input.PadRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PadRulesTest {
    private val slop = 21f
    private val hold = 350L

    @Test
    fun aQuickStillTwoFingerTapIsARightClick() {
        assertTrue(PadRules.twoFingerIsRightClick(maxTravelPx = 0f, slopPx = slop, durationMs = 120, holdMs = hold))
        assertTrue(PadRules.twoFingerIsRightClick(maxTravelPx = slop, slopPx = slop, durationMs = 349, holdMs = hold))
    }

    @Test
    fun aTwoFingerSwipeOrLongHoldIsNot() {
        // The finding: both used to open the host's context menu on release.
        assertFalse(PadRules.twoFingerIsRightClick(maxTravelPx = 80f, slopPx = slop, durationMs = 150, holdMs = hold))
        assertFalse(PadRules.twoFingerIsRightClick(maxTravelPx = 2f, slopPx = slop, durationMs = 350, holdMs = hold))
        assertFalse(PadRules.twoFingerIsRightClick(maxTravelPx = 2f, slopPx = slop, durationMs = 2_000, holdMs = hold))
    }

    @Test
    fun thePadTakesTheLeftoverHeightButNeverLessThanTheMinimum() {
        // A tall phone: the pad gets what the header and buttons leave.
        assertEquals(1_200, PadRules.padHeight(viewportPx = 2_000, fixedPx = 800, minPadPx = 400))
        // The finding: a 480 x 240 dp window left the pad nothing. Now it keeps the
        // minimum and the screen scrolls by the difference.
        assertEquals(400, PadRules.padHeight(viewportPx = 600, fixedPx = 900, minPadPx = 400))
        assertEquals(400, PadRules.padHeight(viewportPx = 1_300, fixedPx = 900, minPadPx = 400))
    }
}
