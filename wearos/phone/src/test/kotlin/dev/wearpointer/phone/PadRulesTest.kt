package dev.wearpointer.phone

import dev.wearpointer.phone.input.PadRules
import dev.wearpointer.phone.input.TouchTravel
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

    @Test
    fun aDisplacementThatFirstShowsAtTheLiftStillRulesOutTheTap() {
        // The finding: only pressed changes were measured, so a finger that reported its
        // 80 px move only in its up event still made a right click.
        val travel = TouchTravel()
        travel.track(pointerId = 1, x = 100f, y = 100f)
        travel.track(pointerId = 2, x = 300f, y = 100f)
        travel.track(pointerId = 1, x = 100f, y = 100f)
        travel.track(pointerId = 2, x = 300f, y = 100f)
        assertEquals(0f, travel.max, 0f)
        // Both fingers lift; finger 2 lifts 80 px to the right of where it went down.
        travel.track(pointerId = 1, x = 100f, y = 100f)
        travel.track(pointerId = 2, x = 380f, y = 100f)
        assertEquals(80f, travel.max, 0.001f)
        assertFalse(PadRules.twoFingerIsRightClick(maxTravelPx = travel.max, slopPx = slop, durationMs = 120, holdMs = hold))
    }

    @Test
    fun travelIsTheFarthestOfAnyFingerFromItsOwnStart() {
        val travel = TouchTravel()
        travel.track(pointerId = 7, x = 0f, y = 0f)
        travel.track(pointerId = 7, x = 3f, y = 4f)
        travel.track(pointerId = 9, x = 50f, y = 50f)
        travel.track(pointerId = 7, x = 0f, y = 1f)
        assertEquals(5f, travel.max, 0.001f)
        assertTrue(PadRules.twoFingerIsRightClick(maxTravelPx = travel.max, slopPx = slop, durationMs = 120, holdMs = hold))
    }
}
