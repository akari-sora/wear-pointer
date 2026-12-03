package dev.wearpointer

import dev.wearpointer.PointerRuntime.Role
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class PointerRuntimeSessionTest {
    private val effects = mutableListOf<String>()
    private fun start(queue: MutableList<Runnable>) = PointerRuntime.startSession(
        Role.WATCH_ADVERTISES, queue::add, switchTransport = { effects += it.name },
    ) {
        effects += "wake lock"
        effects += "sensors"
    }

    @After fun stop() = PointerRuntime.teardown()

    @Test fun stopBeforeStartupInvalidatesSensorsRadioRoleSwitchAndPauseWork() {
        val queue = mutableListOf<Runnable>()
        start(queue).switchRole(Role.STANDARD_HID)
        PointerRuntime.togglePause()
        assertEquals(3, queue.size)
        PointerRuntime.stop()
        queue.forEach { it.run() }
        assertEquals(emptyList<String>(), effects)
        assertEquals("Stopped", PointerRuntime.state.value.status)
    }

    @Test fun aQueuedRoleSwitchCannotReplaceTheRestartedTransport() {
        val oldQueue = mutableListOf<Runnable>()
        val old = start(oldQueue)
        oldQueue.removeAt(0).run()
        old.switchRole(Role.STANDARD_HID)
        PointerRuntime.teardown()
        effects.clear()

        val newQueue = mutableListOf<Runnable>()
        val current = start(newQueue)
        current.switchRole(Role.DESKTOP_ADVERTISES)
        newQueue.forEach { it.run() }
        oldQueue.single().run()
        assertEquals(listOf("wake lock", "sensors", "WATCH_ADVERTISES", "DESKTOP_ADVERTISES"), effects)
    }
}
