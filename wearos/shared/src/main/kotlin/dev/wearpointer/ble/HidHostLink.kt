package dev.wearpointer.ble

internal enum class HidPairingRelease { RETRY, DISCONNECT_REQUESTED, REOPEN_PROFILE }

/** The live HID target and the single outgoing page awaiting a stack callback. Mutated on the handler. */
internal class HidHostLink<T : Any>(
    private val page: (T) -> Boolean,
    private val sendButtonsUp: (T) -> Boolean,
    private val disconnect: (T) -> Boolean,
    private val resetReports: () -> Unit,
    private val connectionChanged: (Boolean) -> Unit,
) {
    @Volatile var host: T? = null
        private set
    private var releaseDeadlineMs: Long? = null
    val releasingForPairing: Boolean get() = releaseDeadlineMs != null
    private val remaining = ArrayDeque<T>()
    private var paging: T? = null

    fun startWalk(candidates: List<T>) {
        cancelWalk()
        if (host != null) return
        remaining.addAll(candidates)
        pageNext()
    }

    fun pageFailed(device: T) {
        if (paging == device) pageNext()
    }

    private fun pageNext() {
        while (remaining.isNotEmpty()) {
            val device = remaining.removeFirst()
            paging = device
            if (page(device)) return
        }
        paging = null
    }

    fun cancelWalk() {
        paging = null
        remaining.clear()
    }

    fun adopt(device: T) {
        cancelWalk()
        val old = host
        if (old == device) return
        val releasingOld = releasingForPairing
        releaseDeadlineMs = null
        host = device
        resetReports()
        if (old == null) {
            connectionChanged(true)
        } else if (releasingOld) {
            sendButtonsUp(old)
            disconnect(old)
        }
    }

    fun clear() {
        cancelWalk()
        host = null
        releaseDeadlineMs = null
        resetReports()
    }

    /** Give a busy stack a short chance to accept all-buttons-up before dropping the link for pairing. */
    fun releaseForPairing(nowMs: Long): HidPairingRelease {
        val device = host ?: return HidPairingRelease.DISCONNECT_REQUESTED
        val deadline = releaseDeadlineMs ?: (nowMs + RELEASE_TIMEOUT_MS)
        releaseDeadlineMs = deadline
        if (!sendButtonsUp(device) && nowMs < deadline) return HidPairingRelease.RETRY
        if (!disconnect(device)) {
            return if (nowMs < deadline) HidPairingRelease.RETRY else HidPairingRelease.REOPEN_PROFILE
        }
        if (host == device) {
            clear()
            connectionChanged(false)
        }
        return HidPairingRelease.DISCONNECT_REQUESTED
    }

    private companion object {
        const val RELEASE_TIMEOUT_MS = 200L
    }
}
