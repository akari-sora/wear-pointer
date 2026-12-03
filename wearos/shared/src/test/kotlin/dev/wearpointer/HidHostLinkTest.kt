package dev.wearpointer

import dev.wearpointer.ble.HidHostClass
import dev.wearpointer.ble.HidHostFallback
import dev.wearpointer.ble.HidHostLink
import dev.wearpointer.ble.HidPairingRelease
import dev.wearpointer.ble.HidReconnectPolicy
import dev.wearpointer.ble.HidReport
import dev.wearpointer.ble.HidReportScheduler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HidHostLinkTest {
    private val scheduler = HidReportScheduler()
    private val pages = mutableListOf<String>()
    private val refusedPages = mutableSetOf<String>()
    private val connections = mutableListOf<Boolean>()
    private val wire = mutableListOf<String>()
    private var acceptReports = true
    private var acceptDisconnect = true
    private var resets = 0
    private val link = HidHostLink<String>(
        page = { device ->
            pages.add(device)
            device !in refusedPages
        },
        sendButtonsUp = { send(it, 0) },
        disconnect = { device -> acceptDisconnect && wire.add("disconnect $device") },
        resetReports = {
            resets++
            scheduler.clear()
        },
        connectionChanged = { connections.add(it) },
    )

    private fun send(host: String, buttons: Int): Boolean {
        if (acceptReports) wire.add("$host buttons=$buttons")
        return acceptReports
    }

    private fun button(buttons: Int, nowMs: Long) =
        scheduler.submit(HidReport(buttons, 0, 0, 0, buttonEvent = true), nowMs) { send(link.host!!, it.buttons) }

    @Test fun duplicateAdoptionPreservesARefusedButtonUpAndTheConnectionNotification() {
        link.adopt("laptop") // Registration snapshot.
        assertNull(button(1, 0))
        acceptReports = false
        assertEquals(3L, button(0, 1))
        link.adopt("laptop") // CONNECTED for the same address.
        acceptReports = true
        assertNull(scheduler.flushDue(4) { send(link.host!!, it.buttons) })
        assertEquals(listOf("laptop buttons=1", "laptop buttons=0"), wire)
        assertEquals(listOf(true), connections)
        assertEquals(1, resets)
    }

    @Test fun aFailedAcceptedPageContinuesToTheReachableLaptopOnce() {
        val policy = HidReconnectPolicy("remembered", HidHostFallback.COMPUTERS_ONLY) {}
        val bonds = linkedMapOf(
            "laptop" to HidHostClass.COMPUTER, "remembered" to HidHostClass.PHONE, "desktop" to HidHostClass.COMPUTER,
        )
        link.startWalk(policy.candidates(bonds, "laptop", 0))
        link.pageFailed("desktop")
        assertEquals(listOf("remembered"), pages)
        link.pageFailed("remembered")
        link.pageFailed("remembered")
        assertEquals(listOf("remembered", "laptop"), pages)
        link.adopt("laptop")
        link.pageFailed("laptop")
        assertEquals("laptop", link.host)
        assertEquals(listOf("remembered", "laptop"), pages)
    }

    @Test fun replacementClosureAndExhaustionDiscardTheRemainingCandidates() {
        link.startWalk(listOf("old", "stale"))
        refusedPages.add("refused")
        link.startWalk(listOf("refused", "second", "third"))
        link.pageFailed("old")
        link.pageFailed("second")
        link.pageFailed("third")
        link.pageFailed("third")
        assertEquals(listOf("old", "refused", "second", "third"), pages)

        link.startWalk(listOf("new", "cancelled"))
        link.clear() // Stop, role change and Bluetooth off all clear the link.
        link.pageFailed("new")
        assertEquals(listOf("old", "refused", "second", "third", "new"), pages)
    }

    @Test fun pairingSendsButtonUpBeforeDisconnectAndSuppressesPagesToTheReleasedHost() {
        val policy = HidReconnectPolicy(null, HidHostFallback.WATCH) {}
        val bonds = mapOf("pc" to HidHostClass.COMPUTER, "new" to HidHostClass.COMPUTER)
        policy.connected("pc")
        link.adopt("pc")
        assertNull(button(1, 0))
        acceptReports = false
        assertEquals(3L, button(0, 1))
        policy.releaseForPairing(2, 120_000, link.host)
        assertEquals(HidPairingRelease.RETRY, link.releaseForPairing(2))
        assertEquals(listOf("pc buttons=1"), wire)
        acceptReports = true
        assertEquals(HidPairingRelease.DISCONNECT_REQUESTED, link.releaseForPairing(22))
        assertNull(link.host)
        assertEquals(listOf("pc buttons=1", "pc buttons=0", "disconnect pc"), wire)
        assertEquals(listOf(true, false), connections)
        assertFalse(policy.disconnected("pc", 23))
        assertNull(policy.nextRetryDelayMs())
        link.startWalk(policy.candidates(bonds, "pc", 119_999))
        assertEquals(listOf("new"), pages)
        assertEquals("pc", policy.candidates(bonds, "new", 120_002).first())
    }

    @Test fun pairingDropsTheActualLiveHostEvenWhenADifferentBondIsRemembered() {
        val policy = HidReconnectPolicy("saved", HidHostFallback.WATCH) {}
        policy.connected("incoming", bonded = false)
        link.adopt("incoming")
        policy.releaseForPairing(0, 120_000, link.host)
        assertEquals(HidPairingRelease.DISCONNECT_REQUESTED, link.releaseForPairing(0))
        assertEquals(listOf("incoming buttons=0", "disconnect incoming"), wire)
        val bonds = mapOf("saved" to HidHostClass.PHONE, "incoming" to HidHostClass.COMPUTER)
        assertTrue(policy.candidates(bonds, "incoming", 1).isEmpty())
        assertEquals("saved", policy.rememberedHost)
    }

    @Test fun aPermanentlyBusyStackCannotHoldThePairingWindowOpenOnTheOldLink() {
        link.adopt("pc")
        acceptReports = false
        for (now in 0L until 200L step 20) {
            assertEquals(HidPairingRelease.RETRY, link.releaseForPairing(now))
        }
        assertEquals(HidPairingRelease.DISCONNECT_REQUESTED, link.releaseForPairing(200))
        assertNull(link.host)
        assertEquals(listOf("disconnect pc"), wire)
    }

    @Test fun aRejectedDisconnectKeepsTheLinkUntilTheStackAcceptsOrTheProfileMustReopen() {
        link.adopt("pc")
        acceptDisconnect = false
        assertEquals(HidPairingRelease.RETRY, link.releaseForPairing(0))
        assertEquals("pc", link.host)
        assertEquals(listOf(true), connections)
        acceptDisconnect = true
        assertEquals(HidPairingRelease.DISCONNECT_REQUESTED, link.releaseForPairing(20))
        assertEquals(listOf(true, false), connections)

        link.adopt("other")
        acceptDisconnect = false
        assertEquals(HidPairingRelease.RETRY, link.releaseForPairing(100))
        assertEquals(HidPairingRelease.REOPEN_PROFILE, link.releaseForPairing(300))
        assertEquals(listOf(true, false, true), connections)
    }
}
