package dev.wearpointer.ble

enum class HidHostFallback { WATCH, COMPUTERS_ONLY }

internal enum class HidHostClass { COMPUTER, PHONE, AUDIO_VIDEO, WEARABLE, HEALTH, OTHER }

/** Whether an outgoing page is pending after consulting the stack. */
internal enum class HidPageResult(val pending: Boolean?) {
    STARTED(true), ALREADY_CONNECTING(true), NO_PAGE(false), UNKNOWN(null),
}

/**
 * Pair PC keeps the watch from paging the host it was using, so a new host can take the single HID link.
 * The request can span Stop → Start, which creates a new transport and retry budget. A host that connects
 * by itself is never refused: Pair PC is also how people re-pair or wake the computer they already use.
 */
internal class HidPairingWindow {
    private var excluded = emptySet<String>()
    private var untilMs = 0L

    @Synchronized fun excludes(host: String, nowMs: Long) = nowMs < untilMs && host in excluded

    @Synchronized fun release(remembered: String?, active: String?, nowMs: Long, durationMs: Long) {
        val released = setOfNotNull(remembered, active)
        if (released.isNotEmpty() || nowMs >= untilMs) excluded = released
        untilMs = nowMs + durationMs
    }
}

/** Handler-confined HID host selection. Only an established connection earns a saved address. */
internal class HidReconnectPolicy(
    initialHost: String?,
    private val fallback: HidHostFallback,
    private val pairing: HidPairingWindow = HidPairingWindow(),
    private val saveHost: (String?) -> Unit,
) {
    var rememberedHost = initialHost
        private set
    private var connectedHost: String? = null
    private var retryStep: Int? = null
    private var retryPagePending = false
    val retryHost: String? get() = retryStep?.let { rememberedHost }

    fun eligible(address: String, major: HidHostClass, nowMs: Long): Boolean =
        !pairing.excludes(address, nowMs) && (address == rememberedHost || major == HidHostClass.COMPUTER ||
            (fallback == HidHostFallback.WATCH && major == HidHostClass.OTHER))

    /** Keep the stack's eligible plugged-host hint, then computers, then other eligible bonds in order. */
    fun candidates(
        bonded: Map<String, HidHostClass>,
        plugged: String?,
        nowMs: Long,
    ): List<String> {
        rememberedHost?.let { if (it !in bonded) unbonded(it) }
        retryHost?.let { return listOf(it) }
        val result = linkedSetOf<String>()
        rememberedHost?.takeUnless { pairing.excludes(it, nowMs) }?.let { result.add(it) }
        if (plugged != null && bonded[plugged]?.let { eligible(plugged, it, nowMs) } == true) {
            result.add(plugged)
        }
        for ((address, major) in bonded) {
            if (major == HidHostClass.COMPUTER && !pairing.excludes(address, nowMs)) result.add(address)
        }
        for ((address, major) in bonded) {
            if (eligible(address, major, nowMs)) result.add(address)
        }
        return result.toList()
    }

    /** Every established link is accepted, including one from a host Pair PC stopped paging. */
    fun connected(address: String, bonded: Boolean = true) {
        connectedHost = address
        retryStep = null
        if (bonded) remember(address) else if (address == rememberedHost) remember(null)
    }

    /** A failed page also reports DISCONNECTED. Only the loss of a live link starts a budget. */
    fun disconnected(address: String, nowMs: Long): Boolean {
        if (address == rememberedHost) retryPagePending = false
        if (address != connectedHost) return false
        connectedHost = null
        if (address != rememberedHost || pairing.excludes(address, nowMs)) return false
        retryStep = 0
        return true
    }

    fun nextRetryDelayMs(): Long? {
        val step = retryStep ?: return null
        val delay = RETRY_DELAYS_MS.getOrNull(step)
        retryStep = if (delay == null) null else step + 1
        return delay
    }

    /** Advance one scheduled tick. A cancelled page gets its next chance on a later tick. */
    fun retryTick(page: () -> HidPageResult, cancelPage: () -> Unit): Long? {
        if (retryStep == null) return null
        val wasPending = retryPagePending
        val result = page()
        val pending = result.pending ?: wasPending
        val nextDelay = nextRetryDelayMs()
        retryPagePending = pending && nextDelay != null
        if (pending && (nextDelay == null || (wasPending && result == HidPageResult.ALREADY_CONNECTING))) {
            cancelPage()
        }
        // Cancellation can discover an already-connected host and adopt it synchronously.
        return nextDelay.takeIf { retryStep != null }
    }

    /** Stop, role changes, and loss of the radio/profile invalidate the live link. */
    fun transportClosed() {
        connectedHost = null
        retryStep = null
    }

    fun unplugged(address: String) {
        retryStep = null
        unbonded(address)
    }

    fun unbonded(address: String) {
        if (connectedHost == address) connectedHost = null
        if (rememberedHost == address) {
            retryStep = null
            remember(null)
        }
    }

    /** Stop paging the current host during discoverability. The bond and incoming links are untouched. */
    fun releaseForPairing(nowMs: Long, durationMs: Long, active: String? = connectedHost): String? {
        pairing.release(rememberedHost, active, nowMs, durationMs)
        transportClosed()
        return rememberedHost
    }

    private fun remember(address: String?) {
        if (rememberedHost == address) return
        rememberedHost = address
        saveHost(address)
    }

    private companion object {
        val RETRY_DELAYS_MS = longArrayOf(2_000, 5_000, 10_000, 30_000, 60_000)
    }
}
