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
    private var nowMs = 0L
    private val timers = mutableMapOf<Runnable, Long>()
    private var acceptReports = true
    private var acceptDisconnect = true
    private var resets = 0
    private val link = HidHostLink<String>(
        page = { device ->
            pages.add(device)
            device !in refusedPages
        },
        cancelPage = { wire.add("cancel $it") },
        postDelayed = { task, delay -> assertNull(timers.put(task, nowMs + delay)) },
        removeCallbacks = { timers.remove(it) },
        sendButtonsUp = { send(it, 0) },
        disconnect = { device -> acceptDisconnect && wire.add("disconnect $device") },
        resetReports = {
            resets++
            scheduler.clear()
        },
        connectionChanged = { connections.add(it) },
    )

    private fun advanceTo(timeMs: Long) {
        while (true) {
            val next = timers.minByOrNull { it.value } ?: break
            if (next.value > timeMs) break
            nowMs = next.value
            timers.remove(next.key)
            next.key.run()
        }
        nowMs = timeMs
    }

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

    @Test fun hungWalkPageIsCancelledAndTheNextHostCanConnect() {
        link.startWalk(listOf("offline", "laptop", "spare"))
        advanceTo(14_999)
        assertEquals(listOf("offline"), pages)
        assertTrue(wire.isEmpty())
        advanceTo(15_000)
        assertEquals(listOf("cancel offline"), wire)
        assertEquals(listOf("offline", "laptop"), pages)
        link.pageFailed("offline") // Late DISCONNECTED from cancellation.
        advanceTo(29_999)
        link.adopt("laptop")
        assertTrue(timers.isEmpty())
        advanceTo(120_000)
        assertEquals("laptop", link.host)
        assertEquals(listOf("offline", "laptop"), pages)
        assertEquals(listOf("cancel offline"), wire)
    }

    @Test fun aRefusedHandoffRetriesAsSoonAsTheOldHostDisconnects() {
        refusedPages.add("laptop")
        link.startWalk(listOf("offline", "laptop", "spare"))
        advanceTo(15_000)
        assertEquals(listOf("offline", "laptop"), pages)
        advanceTo(15_100)
        refusedPages.remove("laptop")
        link.pageFailed("offline")
        link.adopt("laptop")
        advanceTo(120_000)
        assertEquals(listOf("offline", "laptop", "laptop"), pages)
        assertEquals(listOf("cancel offline"), wire)
        assertTrue(timers.isEmpty())
    }

    @Test fun aMissingDisconnectCallbackCannotHoldUpARefusedHandoff() {
        refusedPages.add("unavailable")
        link.startWalk(listOf("offline", "unavailable", "laptop"))
        advanceTo(15_999)
        assertEquals(listOf("offline", "unavailable"), pages)
        advanceTo(16_000)
        assertEquals(listOf("offline", "unavailable", "unavailable", "laptop"), pages)
        link.pageFailed("offline")
        link.adopt("laptop")
        assertTrue(timers.isEmpty())
    }

    @Test fun stopDuringARefusedHandoffCancelsItsRetry() {
        refusedPages.add("laptop")
        link.startWalk(listOf("offline", "laptop"))
        advanceTo(15_000)
        link.clear()
        assertTrue(timers.isEmpty())
        link.pageFailed("offline")
        advanceTo(120_000)
        assertEquals(listOf("offline", "laptop"), pages)
    }

    @Test fun disconnectedAndStopRemoveTheOldPageDeadlines() {
        link.startWalk(listOf("first", "second", "third"))
        advanceTo(4_000)
        link.pageFailed("first")
        advanceTo(18_999)
        assertEquals(listOf("first", "second"), pages)
        link.clear() // Stop, role change and Bluetooth off.
        assertTrue(timers.isEmpty())
        advanceTo(120_000)
        assertTrue(wire.isEmpty())
        assertEquals(listOf("first", "second"), pages)
    }

    @Test fun replacingAWalkToTheSameHostStartsANewDeadlineAndExhaustsOnce() {
        link.startWalk(listOf("first", "stale"))
        advanceTo(7_000)
        link.startWalk(listOf("first", "last"))
        advanceTo(21_999)
        assertTrue(wire.isEmpty())
        advanceTo(22_000)
        assertEquals(listOf("first", "first", "last"), pages)
        advanceTo(37_000)
        assertEquals(listOf("cancel first", "cancel last"), wire)
        assertTrue(timers.isEmpty())
        link.pageFailed("last")
        advanceTo(120_000)
        assertEquals(listOf("first", "first", "last"), pages)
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
