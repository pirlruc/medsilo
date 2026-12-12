package com.pirlruc.medsilo.data

import androidx.room.withTransaction
import com.pirlruc.medsilo.data.local.MedsiloDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * `RoomDatabase.isOpen` lags while a close is pending behind an open transaction, so a close that has begun is also
 * recognised by Room's own message for it. Anything else that throws `IllegalStateException` is a bug and must not read as a lock.
 */
internal fun closedUnderneath(error: IllegalStateException): Boolean = error.message.orEmpty().contains("is closed")

/**
 * Runs [block] as a vault child, in a transaction unless [transaction] is false. The caller's own cancellation
 * propagates; a vault closed by lock or person switch, or a database closed underneath, gives [locked].
 */
internal suspend fun <T> MedsiloDatabase.committed(vault: Vault, locked: T, transaction: Boolean = true, block: suspend () -> T): T = try {
    vault.inVault { if (transaction) withTransaction { block() } else block() }
} catch (_: CancellationException) {
    // The vault was cancelled while the caller was not; the caller's own cancellation is rethrown here.
    currentCoroutineContext().ensureActive()
    locked
} catch (error: IllegalStateException) {
    // Room reports a closed database this way. Anything else is a bug and must not read as a lock.
    if (isOpen && !closedUnderneath(error)) throw error
    locked
}
