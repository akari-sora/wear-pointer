package dev.wearpointer

import dev.wearpointer.ble.HidHostClass
import dev.wearpointer.ble.HidHostFallback
import dev.wearpointer.ble.HidPageResult
import dev.wearpointer.ble.HidPairingWindow
import dev.wearpointer.ble.HidReconnectPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HidReconnectPolicyTest {
    private val writes = mutableListOf<String?>()
    private fun policy(saved: String? = null, fallback: HidHostFallback = HidHostFallback.WATCH) =
        HidReconnectPolicy(saved, fallback) { writes.add(it) }

    private val bonds = linkedMapOf(
        "keyboard" to HidHostClass.OTHER, "phone" to HidHostClass.PHONE, "pc2" to HidHostClass.COMPUTER,
        "tv" to HidHostClass.AUDIO_VIDEO, "watch" to HidHostClass.WEARABLE, "pc1" to HidHostClass.COMPUTER,
        "monitor" to HidHostClass.HEALTH, "unknown" to HidHostClass.OTHER,
    )

    @Test fun rememberedHostWinsForEveryClassAndEitherFallback() {
        for (fallback in HidHostFallback.entries) {
            for (address in bonds.keys) {
                val order = policy(address, fallback).candidates(bonds, plugged = "pc1", nowMs = 0).toList()
                assertEquals(address, order.first())
                assertEquals(1, order.count { it == address })
            }
        }
        assertTrue(writes.isEmpty())
    }

    @Test fun watchKeepsPluggedHintComputerPriorityAndStableFallbackOrder() {
        val hosts = policy()
        val normal = listOf("pc2", "pc1", "keyboard", "unknown")
        assertEquals(normal, hosts.candidates(bonds, null, 0).toList())
        assertEquals(normal, hosts.candidates(bonds, "phone", 0).toList())
        assertEquals(normal, hosts.candidates(bonds, "unbonded", 0).toList())
        assertEquals(listOf("unknown", "pc2", "pc1", "keyboard"), hosts.candidates(bonds, "unknown", 0).toList())
    }

    @Test fun phoneOnlyPagesComputersIncludingForThePluggedHintAndNewBonds() {
        val hosts = policy(fallback = HidHostFallback.COMPUTERS_ONLY)
        for ((address, major) in bonds) {
            assertEquals(major == HidHostClass.COMPUTER, hosts.eligible(address, major, 0))
        }
        assertEquals(listOf("pc2", "pc1"), hosts.candidates(bonds, "keyboard", 0).toList())
        assertEquals(listOf("pc1", "pc2"), hosts.candidates(bonds, "pc1", 0).toList())
    }

    @Test fun onlyAnEstablishedHostIsPersistedAndARepeatedCallbackDoesNotRewriteIt() {
        val hosts = policy()
        hosts.candidates(bonds, "pc1", 0)
        assertFalse(hosts.disconnected("pc1", nowMs = 0))
        assertTrue(writes.isEmpty())
        hosts.connected("phone")
        hosts.connected("phone")
        hosts.connected("tv")
        assertEquals(listOf("phone", "tv"), writes)
        assertEquals("tv", policy(writes.last()).candidates(bonds, "pc1", 3).first())
    }

    @Test fun onlyTheLostLiveHostRetriesAtFiveDelaysAndFailedPagesCannotRestartIt() {
        val hosts = policy("phone")
        assertFalse(hosts.disconnected("phone", nowMs = 0))
        assertNull(hosts.nextRetryDelayMs())
        hosts.connected("phone")
        assertFalse(hosts.disconnected("pc1", nowMs = 0))
        assertTrue(hosts.disconnected("phone", nowMs = 0))
        for (delay in listOf(2_000L, 5_000L, 10_000L, 30_000L, 60_000L)) {
            assertEquals(delay, hosts.nextRetryDelayMs())
            assertEquals("phone", hosts.retryHost)
            assertEquals(listOf("phone"), hosts.candidates(bonds, "pc1", 0))
            assertFalse(hosts.disconnected("phone", nowMs = 0))
        }
        assertNull(hosts.nextRetryDelayMs())
        assertNull(hosts.retryHost)
        // Reopening can walk the bonds again without replenishing the timer budget.
        assertEquals(listOf("phone", "pc2", "pc1", "keyboard", "unknown"), hosts.candidates(bonds, null, 200_000))
        assertFalse(hosts.disconnected("phone", nowMs = 0))
        assertNull(hosts.nextRetryDelayMs())
    }

    /** A page started with the radio off stays CONNECTING until explicitly cancelled. */
    private class RetryRadio(val radioBackAtMs: Long) {
        val hosts = HidReconnectPolicy("phone", HidHostFallback.WATCH) {}
        val pages = mutableListOf<Long>()
        val cancellations = mutableListOf<Long>()
        val ticks = mutableListOf<Long>()
        var paging = false
        var connectedAtMs: Long? = null

        fun run() {
            hosts.connected("phone")
            assertTrue(hosts.disconnected("phone", 0))
            var now = 0L
            var delay = hosts.nextRetryDelayMs()
            while (delay != null && hosts.retryHost != null) {
                now += delay
                ticks.add(now)
                var reachable = false
                delay = hosts.retryTick(
                    page = {
                        if (paging) HidPageResult.ALREADY_CONNECTING else {
                            pages.add(now)
                            paging = true
                            reachable = now >= radioBackAtMs
                            HidPageResult.STARTED
                        }
                    },
                    cancelPage = {
                        cancellations.add(now)
                        paging = false
                        assertFalse(hosts.disconnected("phone", now))
                    },
                )
                if (paging && reachable) {
                    hosts.connected("phone")
                    connectedAtMs = now
                    paging = false
                }
            }
        }
    }

    @Test fun aFourSecondRadioOutageReconnectsOnAFreshPage() {
        val radio = RetryRadio(radioBackAtMs = 4_000)
        radio.run()
        assertEquals(listOf(2_000L, 17_000L), radio.pages)
        assertEquals(listOf(7_000L), radio.cancellations)
        assertEquals(17_000L, radio.connectedAtMs)
        assertNull(radio.hosts.retryTick({ error("page after connect") }, { error("cancel after connect") }))
    }

    @Test fun anOfflineHostHasNoPendingPageOrFurtherRetriesAfterTheFifthTick() {
        val radio = RetryRadio(radioBackAtMs = Long.MAX_VALUE)
        radio.run()
        assertEquals(listOf(2_000L, 7_000L, 17_000L, 47_000L, 107_000L), radio.ticks)
        assertEquals(listOf(2_000L, 17_000L, 107_000L), radio.pages)
        assertEquals(listOf(7_000L, 47_000L, 107_000L), radio.cancellations)
        assertFalse(radio.paging)
        assertFalse(radio.hosts.disconnected("phone", 120_000))
        assertNull(radio.hosts.retryTick({ error("sixth page") }, { error("sixth cancellation") }))
    }

    @Test fun onlyAnUninterruptedConnectingIntervalCancelsThePage() {
        val hosts = policy("phone")
        hosts.connected("phone")
        assertTrue(hosts.disconnected("phone", 0))
        assertEquals(2_000L, hosts.nextRetryDelayMs())
        assertEquals(5_000L, hosts.retryTick({ HidPageResult.STARTED }, { error("fresh page") }))
        assertFalse(hosts.disconnected("phone", 3_000))
        assertEquals(10_000L, hosts.retryTick({ HidPageResult.ALREADY_CONNECTING }, { error("new interval") }))
        assertFalse(hosts.disconnected("unrelated", 8_000))
        var cancellations = 0
        assertEquals(30_000L, hosts.retryTick({ HidPageResult.ALREADY_CONNECTING }, { cancellations++ }))
        assertEquals(1, cancellations)
    }

    @Test fun anUnacknowledgedCancellationStillExpiresWithAnUnavailableFinalSnapshot() {
        val hosts = policy("phone")
        hosts.connected("phone")
        assertTrue(hosts.disconnected("phone", 0))
        assertEquals(2_000L, hosts.nextRetryDelayMs())
        var cancellations = 0
        val results = listOf(
            HidPageResult.STARTED, HidPageResult.ALREADY_CONNECTING, HidPageResult.ALREADY_CONNECTING,
            HidPageResult.ALREADY_CONNECTING, HidPageResult.UNKNOWN,
        )
        val delays = results.map { result -> hosts.retryTick({ result }, { cancellations++ }) }
        assertEquals(listOf(5_000L, 10_000L, 30_000L, 60_000L, null), delays)
        assertEquals(4, cancellations)
        assertNull(hosts.retryHost)
    }

    @Test fun anySuccessfulConnectionCancelsTheOldBudgetAndANewLossGetsItsOwn() {
        val hosts = policy()
        hosts.connected("phone")
        hosts.disconnected("phone", nowMs = 0)
        hosts.nextRetryDelayMs()
        hosts.connected("pc1")
        assertNull(hosts.nextRetryDelayMs())
        assertFalse(hosts.disconnected("phone", nowMs = 0))
        assertTrue(hosts.disconnected("pc1", nowMs = 0))
        assertEquals(2_000L, hosts.nextRetryDelayMs())
        assertEquals("pc1", hosts.retryHost)
    }

    @Test fun stopRoleChangeAndBluetoothOffCancelPendingWorkAndIgnoreLateDisconnects() {
        val hosts = policy()
        hosts.connected("tv")
        hosts.disconnected("tv", nowMs = 0)
        hosts.nextRetryDelayMs()
        hosts.transportClosed()
        assertNull(hosts.retryHost)
        assertNull(hosts.nextRetryDelayMs())
        assertNull(hosts.retryTick({ error("page after Stop") }, { error("cancel after Stop") }))
        hosts.connected("tv")
        hosts.transportClosed()
        assertFalse(hosts.disconnected("tv", nowMs = 0))
        assertEquals("tv", hosts.rememberedHost)
    }

    @Test fun unplugForgetsTheMatchingHostInEitherCallbackOrder() {
        for (disconnectFirst in listOf(false, true)) {
            val hosts = policy()
            hosts.connected("tv")
            if (disconnectFirst) hosts.disconnected("tv", nowMs = 0)
            hosts.unplugged("tv")
            assertFalse(hosts.disconnected("tv", nowMs = 0))
            assertNull(hosts.retryHost)
            assertNull(hosts.nextRetryDelayMs())
            assertNull(hosts.rememberedHost)
            assertFalse("tv" in hosts.candidates(bonds, "tv", 0))
        }
        assertEquals(listOf("tv", null, "tv", null), writes)
    }

    @Test fun unrelatedUnbondLeavesRetriesAloneAndUnrelatedUnplugCancelsWithoutForgetting() {
        val hosts = policy("phone")
        hosts.connected("phone")
        hosts.disconnected("phone", nowMs = 0)
        hosts.unbonded("pc2")
        assertEquals("phone", hosts.retryHost)
        hosts.unplugged("pc1")
        assertNull(hosts.nextRetryDelayMs())
        assertEquals("phone", hosts.rememberedHost)
        assertTrue(writes.isEmpty())
    }

    @Test fun unbondBroadcastOrMissingStartupBondEachEraseTheSavedHost() {
        val hosts = policy("phone")
        hosts.connected("phone")
        hosts.disconnected("phone", nowMs = 0)
        hosts.unbonded("phone")
        assertNull(hosts.nextRetryDelayMs())
        assertNull(hosts.rememberedHost)
        val restarted = policy("tv")
        assertEquals("pc2", restarted.candidates(bonds - "tv", "tv", 0).first())
        assertNull(restarted.rememberedHost)
        assertEquals(listOf(null, null), writes)
    }

    @Test fun pairPcStopsPagingTheReleasedHostAndLetsANewHostWin() {
        for (disconnected in listOf(false, true)) {
            val hosts = policy()
            hosts.connected("phone")
            if (disconnected) hosts.disconnected("phone", nowMs = 0)
            assertEquals("phone", hosts.releaseForPairing(10, 120_000))
            assertNull(hosts.nextRetryDelayMs())
            assertEquals("phone", hosts.rememberedHost)
            assertFalse(hosts.disconnected("phone", nowMs = 11))
            val order = hosts.candidates(bonds, "phone", 12)
            assertEquals("pc2", order.first())
            assertFalse("phone" in order)
            hosts.connected("pc2")
            assertEquals("pc2", hosts.rememberedHost)
        }
        assertEquals(listOf("phone", "pc2", "phone", "pc2"), writes)
    }

    @Test fun aReleasedHostCanConnectByItselfButIsNotPagedDuringTheWindow() {
        val hosts = policy("pc1")
        hosts.releaseForPairing(0, 120_000)
        assertFalse("pc1" in hosts.candidates(bonds, null, 1))
        hosts.connected("pc1")
        assertEquals("pc1", hosts.rememberedHost)
        assertFalse(hosts.disconnected("pc1", nowMs = 2))
        assertNull(hosts.nextRetryDelayMs())
        assertFalse("pc1" in hosts.candidates(bonds, "pc1", 119_999))
        hosts.connected("pc1")
        assertTrue(hosts.disconnected("pc1", nowMs = 120_000))
        assertEquals(2_000L, hosts.nextRetryDelayMs())
        assertEquals("pc1", hosts.retryHost)
    }

    @Test fun pairingAlsoExcludesTheReleasedComputerFromFallbackUntilTheWindowEnds() {
        val hosts = policy("pc1")
        hosts.releaseForPairing(0, 120_000)
        hosts.releaseForPairing(100, 120_000)
        assertFalse("pc1" in hosts.candidates(bonds, "pc1", 120_099))
        assertEquals("pc1", hosts.candidates(bonds, "pc1", 120_100).first())
        hosts.connected("pc1")
        assertTrue(writes.isEmpty())
    }

    @Test fun anUnsuccessfulPairingWindowRestoresPriorityForEveryRememberedClass() {
        for (fallback in HidHostFallback.entries) {
            for (address in bonds.keys) {
                val hosts = policy(address, fallback)
                hosts.releaseForPairing(10, 120_000)
                assertFalse(address in hosts.candidates(bonds, address, 120_009))
                assertEquals(address, hosts.candidates(bonds, "pc1", 120_010).first())
                assertEquals(address, hosts.rememberedHost)
            }
        }
        assertTrue(writes.isEmpty())
    }

    @Test fun aNewPairingRequestFromTheReplacementComputerCanSwitchBack() {
        val hosts = policy("pc1")
        hosts.releaseForPairing(0, 120_000)
        hosts.connected("pc2")
        hosts.releaseForPairing(100, 120_000)
        val order = hosts.candidates(bonds, "pc1", 101)
        assertEquals("pc1", order.first())
        assertFalse("pc2" in order)
        assertEquals("pc2", hosts.rememberedHost)
    }

    @Test fun pairPcWhileStoppedStillReleasesTheHostForTheNextTransport() {
        val window = HidPairingWindow()
        var saved: String? = "pc1"
        fun newTransport() = HidReconnectPolicy(saved, HidHostFallback.WATCH, window) { saved = it }
        newTransport().releaseForPairing(10, 120_000)
        assertEquals("pc1", saved)
        val started = newTransport()
        assertEquals(listOf("pc2", "keyboard", "unknown"), started.candidates(bonds, "pc1", 11))
        started.connected("pc2")
        assertEquals("pc2", saved)
    }

    @Test fun lateConnectedCallbackAfterUnbondDoesNotRestoreTheSavedAddress() {
        val hosts = policy("phone")
        hosts.unbonded("phone")
        hosts.connected("phone", bonded = false)
        assertNull(hosts.rememberedHost)
        assertFalse(hosts.disconnected("phone", nowMs = 0))
        assertNull(hosts.nextRetryDelayMs())
        hosts.connected("phone", bonded = false)
        hosts.connected("phone", bonded = true)
        assertEquals(listOf(null, "phone"), writes)
    }
}
