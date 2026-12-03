package dev.wearpointer.phone

import dev.wearpointer.phone.input.AimEdge
import dev.wearpointer.phone.input.NotchCounter
import dev.wearpointer.phone.input.PhoneStatus
import dev.wearpointer.phone.input.ScreenEdge
import dev.wearpointer.phone.input.ScrollScale
import dev.wearpointer.phone.input.TouchUnits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InputLogicTest {
    @Test
    fun touchUnitsUseThePhysicalDensityWhenPlausible() {
        val units = TouchUnits(xdpi = 422.0f, ydpi = 424.0f, densityDpi = 420)
        assertEquals(25.4f / 422.0f, units.mmPerPxX, 1e-6f)
        assertEquals(25.4f / 424.0f, units.mmPerPxY, 1e-6f)
        // 422 px across is one inch.
        assertEquals(25.4f, units.mmX(422f), 1e-4f)
    }

    @Test
    fun touchUnitsFallBackWhenThePanelReportsAPlaceholder() {
        // A 480 dpi phone that reports 160 for xdpi, and NaN for ydpi.
        val units = TouchUnits(xdpi = 160f, ydpi = Float.NaN, densityDpi = 480)
        assertEquals(25.4f / 480f, units.mmPerPxX, 1e-6f)
        assertEquals(25.4f / 480f, units.mmPerPxY, 1e-6f)
        assertEquals(480f, TouchUnits.pick(5000f, 480), 0f)
        assertEquals(480f, TouchUnits.pick(10f, 480), 0f)
        // A tablet's 276 dpi panel against a 320 logical density is believable.
        assertEquals(276f, TouchUnits.pick(276f, 320), 0f)
    }

    @Test
    fun aimEdgeFollowsTheDisplayRotation() {
        assertEquals(ScreenEdge.TOP, AimEdge.forRotation(0))
        assertEquals(ScreenEdge.LEFT, AimEdge.forRotation(1))
        assertEquals(ScreenEdge.BOTTOM, AimEdge.forRotation(2))
        assertEquals(ScreenEdge.RIGHT, AimEdge.forRotation(3))
    }

    @Test
    fun scrollStripMovesLikeTheBezel() {
        val density = 2.625f
        val notch = ScrollScale.NOTCH_TRAVEL_DP * density
        // Finger up by one notch of travel: one clockwise notch, which scrolls the page down.
        assertEquals(ScrollScale.NOTCH_PX, ScrollScale.bezelPixels(-notch, density), 1e-3f)
        assertEquals(-ScrollScale.NOTCH_PX, ScrollScale.bezelPixels(notch, density), 1e-3f)
        assertEquals(0f, ScrollScale.bezelPixels(10f, 0f), 0f)
    }

    @Test
    fun notchCounterTicksOncePerWholeNotchEitherWay() {
        val counter = NotchCounter(notchPx = 100f)
        assertEquals(0, counter.add(60f))
        assertEquals(1, counter.add(60f))
        assertEquals(2, counter.add(200f))
        assertEquals(0, counter.add(-50f))
        assertEquals(1, counter.add(-130f))
        counter.reset()
        assertEquals(0, counter.add(-99f))
    }

    @Test
    fun statusTextsMapLikeTheWatchCapsule() {
        assertEquals(PhoneStatus.Stopped, PhoneStatus.from("Stopped", connected = true, paused = true))
        assertEquals(
            PhoneStatus.SensorGap,
            PhoneStatus.from("Sensor gap — recentered; press Center if the cursor is off", true, true),
        )
        assertEquals(PhoneStatus.Paused, PhoneStatus.from("Paused — tracks while awake", true, true))
        assertEquals(PhoneStatus.Connected, PhoneStatus.from("Advertising", connected = true, paused = false))
        assertEquals(
            PhoneStatus.LinkDropped("notify failed"),
            PhoneStatus.from("Link dropped — notify failed", false, false),
        )
        assertEquals(PhoneStatus.Discoverable, PhoneStatus.from("Discoverable for 2 min", false, false))
        assertEquals(PhoneStatus.BluetoothOff, PhoneStatus.from("Bluetooth is off", false, false))
        assertEquals(
            PhoneStatus.PairInComputerSettings,
            PhoneStatus.from("Pair watch in PC Bluetooth", false, false),
        )
        assertEquals(PhoneStatus.HidReady, PhoneStatus.from("HID ready — pair PC", false, false))
        assertEquals(PhoneStatus.HidUnsupported, PhoneStatus.from("BT HID unsupported", false, false))
        assertEquals(PhoneStatus.Advertising, PhoneStatus.from("Advertising", false, false))
        assertEquals(PhoneStatus.WaitingForLink, PhoneStatus.from("Waiting for link", false, false))
        assertEquals(PhoneStatus.Scanning, PhoneStatus.from("Scanning for desktop", false, false))
        assertEquals(PhoneStatus.Connecting, PhoneStatus.from("Connecting", false, false))
        assertEquals(PhoneStatus.Starting, PhoneStatus.from("Starting radio", false, false))
        assertEquals(PhoneStatus.PermissionNeeded, PhoneStatus.from("Bluetooth permission needed", false, false))
        assertEquals(
            PhoneStatus.SensorMissing,
            PhoneStatus.from("Gyroscope or gravity sensor missing", false, false),
        )
        assertEquals(
            PhoneStatus.CannotAdvertise,
            PhoneStatus.from("Watch cannot advertise BLE. Switch to BT HID.", false, false),
        )
        val other = PhoneStatus.from("GATT service failed (133)", false, false)
        assertTrue(other is PhoneStatus.Other)
        assertEquals("GATT service failed (133)", (other as PhoneStatus.Other).text)
    }
}
