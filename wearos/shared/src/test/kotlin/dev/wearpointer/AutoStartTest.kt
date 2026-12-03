package dev.wearpointer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoStartTest {
    /** The app's preferences, which outlive the process. */
    private var stored = false
    private fun newProcess() = StopRecord(read = { stored }, write = { stored = it })

    @Test fun aFreshLaunchStartsEvenAfterAStop() {
        val record = newProcess()
        record.stop()
        assertTrue(AutoStart.shouldStart(restored = false, stoppedByUser = record.stopped))
    }

    @Test fun aConfigurationChangeAfterStopKeepsItStopped() {
        val record = newProcess()
        record.start()
        record.stop()
        assertFalse(AutoStart.shouldStart(restored = true, stoppedByUser = record.stopped))
    }

    @Test fun aProcessDeathAfterStopKeepsItStopped() {
        newProcess().apply { start(); stop() }
        val restoredProcess = newProcess()
        assertFalse(AutoStart.shouldStart(restored = true, stoppedByUser = restoredProcess.stopped))
    }

    @Test fun aNotificationStopAfterTheStateWasSavedSurvivesAProcessDeath() {
        val running = newProcess()
        running.start()
        // The activity saved its state now (moving to the background), then the user pressed Stop
        // in the notification, then the system killed the process.
        running.stop()
        assertFalse(AutoStart.shouldStart(restored = true, stoppedByUser = newProcess().stopped))
    }

    @Test fun aProcessDeathWhileRunningStartsAgain() {
        newProcess().start()
        val restoredProcess = newProcess()
        assertTrue(AutoStart.shouldStart(restored = true, stoppedByUser = restoredProcess.stopped))
    }

    @Test fun startingAgainClearsAnEarlierStop() {
        newProcess().stop()
        val next = newProcess()
        next.start()
        assertFalse(newProcess().stopped)
        assertTrue(AutoStart.shouldStart(restored = true, stoppedByUser = next.stopped))
    }
}
