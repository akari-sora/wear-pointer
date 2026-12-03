package dev.wearpointer

/**
 * Whether an activity being created starts the pointer service.
 *
 * A fresh launch always starts it: opening the app means "use it". A
 * recreation (rotation, a font, locale or display size change) and a restore
 * after the system killed the process start it only if the user had not
 * stopped it ([StopRecord]).
 */
object AutoStart {
    /**
     * @param restored the activity has a saved state (recreated, or restored in a new process).
     * @param stoppedByUser the user's Stop is still in force ([PointerRuntime.stoppedByUser]).
     */
    fun shouldStart(restored: Boolean, stoppedByUser: Boolean): Boolean = !restored || !stoppedByUser
}

/**
 * The user's Stop, in memory and in persisted storage. It has to outlive the
 * process: the user may press Stop in the notification while the app is in
 * the background, after the activity already saved its state, and the system
 * may kill the process before the user comes back. A saved-state flag alone
 * would miss that Stop and start the session again.
 */
class StopRecord(private val read: () -> Boolean, private val write: (Boolean) -> Unit) {
    @Volatile private var here = false

    /** The user stopped the session (the Stop button, the notification's Stop). */
    fun stop() {
        here = true
        write(true)
    }

    /** The service started the session again. */
    fun start() {
        here = false
        write(false)
    }

    /** Stopped in this process, or in an earlier one the system killed. */
    val stopped: Boolean get() = here || read()
}
