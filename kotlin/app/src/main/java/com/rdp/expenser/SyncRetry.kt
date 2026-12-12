package com.rdp.expenser

/**
 * New events always get their own immediate work. Only the dedicated recovery job
 * can enter backoff. After the last attempt the periodic check owns recovery.
 */
internal enum class SyncRetry { NONE, SCHEDULE, RETRY }

internal fun syncRetry(failed: Boolean, recovery: Boolean, attempt: Int): SyncRetry = when {
    !failed -> SyncRetry.NONE
    !recovery -> SyncRetry.SCHEDULE
    attempt < 4 -> SyncRetry.RETRY
    else -> SyncRetry.NONE
}
