package dev.wearpointer

import android.bluetooth.le.AdvertiseCallback.ADVERTISE_FAILED_ALREADY_STARTED
import android.bluetooth.le.AdvertiseCallback.ADVERTISE_FAILED_DATA_TOO_LARGE
import android.bluetooth.le.AdvertiseCallback.ADVERTISE_FAILED_FEATURE_UNSUPPORTED
import android.bluetooth.le.AdvertiseCallback.ADVERTISE_FAILED_INTERNAL_ERROR
import android.bluetooth.le.AdvertiseCallback.ADVERTISE_FAILED_TOO_MANY_ADVERTISERS
import dev.wearpointer.ble.AdvertisingRetryPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AdvertisingRetryPolicyTest {
    private val tasks = mutableListOf<Runnable>()
    private val delays = mutableListOf<Long>()
    private var attempts = 0
    private val policy = AdvertisingRetryPolicy(
        postDelayed = { task, ms ->
            tasks += task
            delays += ms
        },
        remove = tasks::remove,
        retry = { attempts++ },
    )

    @Test fun repeatedTransientFailuresReachThirtySecondsAndStayThere() {
        val errors = listOf(
            ADVERTISE_FAILED_INTERNAL_ERROR, ADVERTISE_FAILED_TOO_MANY_ADVERTISERS,
            ADVERTISE_FAILED_DATA_TOO_LARGE, 99, 99, 99, 99,
        )
        for (error in errors) {
            policy.onFailure(error)
            policy.onFailure(error)
            tasks.removeAt(0).run()
            assertTrue(tasks.isEmpty())
        }
        assertEquals(listOf(1_000L, 2_000L, 5_000L, 10_000L, 30_000L, 30_000L, 30_000L), delays)
        assertEquals(7, attempts)
    }

    @Test fun alreadyStartedAndUnsupportedCancelAnyRetry() {
        for (error in listOf(ADVERTISE_FAILED_ALREADY_STARTED, ADVERTISE_FAILED_FEATURE_UNSUPPORTED)) {
            policy.onFailure(ADVERTISE_FAILED_INTERNAL_ERROR)
            val stale = tasks.single()
            policy.onFailure(error)
            assertTrue(tasks.isEmpty())
            stale.run()
        }
        assertEquals(0, attempts)
    }

    @Test fun aCancelledTimerCannotRetryOrConsumeTheNewCyclesTimer() {
        policy.onFailure(ADVERTISE_FAILED_INTERNAL_ERROR)
        val stale = tasks.single()
        policy.reset()
        assertTrue(tasks.isEmpty())
        policy.onFailure(ADVERTISE_FAILED_INTERNAL_ERROR)
        stale.run()
        assertEquals(0, attempts)
        tasks.single().run()
        assertEquals(1, attempts)
        assertEquals(listOf(1_000L, 1_000L), delays)
    }
}
