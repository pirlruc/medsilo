package com.pirlruc.medsilo.data

/**
 * `RoomDatabase.isOpen` lags while a close is pending behind an open transaction, so a close that has begun is also
 * recognised by Room's own message for it. Anything else that throws `IllegalStateException` is a bug and must not read as a lock.
 */
internal fun closedUnderneath(error: IllegalStateException): Boolean = error.message.orEmpty().contains("is closed")
