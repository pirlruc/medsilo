package com.pirlruc.medsilo.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch

/**
 * Children of the container's vault job on the vault dispatcher. One instance per opened database: every repository of
 * that session shares it, so one lock, eviction, or person switch cancels all of their work.
 */
class Vault(private val scope: CoroutineScope) {
    /** Runs [block] as a vault child whose commits must finish: the caller's cancellation does not cancel it; a vault cancel does. */
    suspend fun <T> inVault(block: suspend () -> T): T = scope.async { block() }.await()

    /**
     * Runs [block] as a vault child. A lock or person switch cancels it (the caller gets `CancellationException`),
     * and so does the caller's own cancellation, unlike [inVault], whose commits must finish.
     */
    suspend fun <T> inVaultCancellable(block: suspend () -> T): T {
        val work = scope.async { block() }
        try {
            return work.await()
        } finally {
            work.cancel()
        }
    }

    /**
     * Runs [action] once, on the vault dispatcher, when the vault is cancelled (lock, eviction, person switch) or the
     * returned handle is disposed. It runs at once when the vault is already cancelled. [action] must not block and
     * must be thread-safe.
     */
    fun onVaultClosed(action: () -> Unit): DisposableHandle {
        val watcher = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                action()
            }
        }
        return DisposableHandle { watcher.cancel() }
    }
}
