package dev.wearpointer.ble

internal enum class HidPairingRelease { RETRY, DISCONNECT_REQUESTED, REOPEN_PROFILE }

/** The live HID target and the single outgoing page awaiting a stack callback. Mutated on the handler. */
internal class HidHostLink<T : Any>(
    private val page: (T) -> Boolean,
    private val cancelPage: (T) -> Unit,
    private val postDelayed: (Runnable, Long) -> Unit,
    private val removeCallbacks: (Runnable) -> Unit,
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
    private var cancelling: T? = null
    private val retryAfterCancel = Runnable {
        cancelling = null
        pageNext()
    }
    private val pageTimeout = Runnable {
        val device = paging ?: return@Runnable
        paging = null
        cancelling = device
        cancelPage(device)
        if (cancelling == device) pageNext()
    }

    fun startWalk(candidates: List<T>) {
        cancelWalk()
        if (host != null) return
        remaining.addAll(candidates)
        pageNext()
    }

    fun pageFailed(device: T) {
        if (cancelling == device) {
            removeCallbacks(retryAfterCancel)
            cancelling = null
            pageNext()
        } else if (paging == device) {
            pageNext()
        }
    }

    private fun pageNext() {
        removeCallbacks(pageTimeout)
        while (remaining.isNotEmpty()) {
            val device = remaining.removeFirst()
            paging = device
            if (page(device)) {
                cancelling = null
                if (paging == device) postDelayed(pageTimeout, PAGE_TIMEOUT_MS)
                return
            }
            if (cancelling != null) {
                // The single HID link may still be busy disconnecting the previous host.
                paging = null
                remaining.addFirst(device)
                postDelayed(retryAfterCancel, DISCONNECT_GRACE_MS)
                return
            }
        }
        paging = null
        cancelling = null
    }

    fun cancelWalk() {
        removeCallbacks(pageTimeout)
        removeCallbacks(retryAfterCancel)
        paging = null
        cancelling = null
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
        // Give a normal Bluetooth page time to complete while bounding each unreachable candidate's turn.
        const val PAGE_TIMEOUT_MS = 15_000L
        const val DISCONNECT_GRACE_MS = 1_000L
        const val RELEASE_TIMEOUT_MS = 200L
    }
}
