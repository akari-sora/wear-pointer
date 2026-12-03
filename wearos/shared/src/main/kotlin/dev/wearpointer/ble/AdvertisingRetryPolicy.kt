package dev.wearpointer.ble

import android.bluetooth.le.AdvertiseCallback.ADVERTISE_FAILED_ALREADY_STARTED
import android.bluetooth.le.AdvertiseCallback.ADVERTISE_FAILED_FEATURE_UNSUPPORTED

/** One pending retry on the peripheral handler. Resetting starts a fresh backoff. */
internal class AdvertisingRetryPolicy(
    private val postDelayed: (Runnable, Long) -> Unit,
    private val remove: (Runnable) -> Unit,
    private val retry: () -> Unit,
) {
    private var step = 0
    private var pending: Runnable? = null

    fun onFailure(error: Int) {
        if (error == ADVERTISE_FAILED_ALREADY_STARTED || error == ADVERTISE_FAILED_FEATURE_UNSUPPORTED) {
            reset()
            return
        }
        if (pending != null) return
        val task = object : Runnable {
            override fun run() {
                if (pending !== this) return
                pending = null
                retry()
            }
        }
        pending = task
        val delay = DELAYS_MS[step]
        step = (step + 1).coerceAtMost(DELAYS_MS.lastIndex)
        postDelayed(task, delay)
    }

    fun reset() {
        pending?.let(remove)
        pending = null
        step = 0
    }

    private companion object {
        val DELAYS_MS = longArrayOf(1_000, 2_000, 5_000, 10_000, 30_000)
    }
}
