package dev.wearpointer

import dev.wearpointer.ble.WatchCentralGattLifecycle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class WatchCentralGattLifecycleTest {
    private data class Gatt(val name: String)
    private val events = mutableListOf<String>()
    private val link = WatchCentralGattLifecycle<Gatt>(
        disconnect = { events += "disconnect ${it.name}" },
        close = { events += "close ${it.name}" },
        ended = { events += it ?: "disconnected" },
        scan = { events += "scan" },
    )

    @Test fun discoveryFailureClosesTheLinkReportsTheStatusAndRescans() {
        val gatt = Gatt("desktop")
        link.current = gatt
        link.finish(gatt, "service discovery failed (133)", running = true)
        assertNull(link.current)
        assertEquals(listOf("disconnect desktop", "close desktop", "service discovery failed (133)", "scan"), events)
    }

    @Test fun aLateDisconnectCannotCloseAReplacementOnTheSameDesktop() {
        val old = Gatt("desktop")
        val replacement = Gatt("desktop")
        link.current = old
        link.finish(old, "service discovery request rejected", running = true)
        events.clear()
        link.current = replacement
        link.finish(old, null, running = true)
        link.finish(old, "service discovery failed (8)", running = true)
        assertSame(replacement, link.current)
        assertEquals(emptyList<String>(), events)
    }

    @Test fun aNormalDisconnectAndStopCloseWithoutAnotherDisconnectRequest() {
        for (running in listOf(true, false)) {
            events.clear()
            val gatt = Gatt("desktop")
            link.current = gatt
            link.finish(gatt, null, running)
            val closed = listOf("close desktop", "disconnected")
            assertEquals(if (running) closed + "scan" else closed, events)
        }
    }
}
