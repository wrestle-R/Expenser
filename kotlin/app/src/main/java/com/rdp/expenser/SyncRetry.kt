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

// Reconciliation accepts only the current pending alert. A choice made on an
// older alert cannot be applied to its replacement.
internal fun obsoleteBalanceChoice(table: String, verb: String, status: Int) =
    table == "alerts" && verb == "POST" && status == 409
