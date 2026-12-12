package com.rdp.expenser

import org.junit.Assert.assertEquals
import org.junit.Test

class SyncRetryTest {
    @Test fun aFailedRefreshOrPeriodicCheckNeverBacksOffItself() {
        for (attempt in listOf(0, 1, 15, 100)) {
            assertEquals(SyncRetry.SCHEDULE, syncRetry(failed = true, recovery = false, attempt = attempt))
        }
    }

    @Test fun onlyRecoveryCanRetryAndItIsBounded() {
        assertEquals(List(4) { SyncRetry.RETRY } + List(3) { SyncRetry.NONE },
            (0..6).map { syncRetry(failed = true, recovery = true, attempt = it) })
    }

    @Test fun successStopsRecovery() {
        for (recovery in listOf(true, false)) {
            assertEquals(SyncRetry.NONE, syncRetry(failed = false, recovery = recovery, attempt = 0))
        }
    }
}
