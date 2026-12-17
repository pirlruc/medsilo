package com.pirlruc.medsilo

/**
 * Runs [block] and drops its failure. For housekeeping that the next start or unlock retries, where a
 * failure only leaves files for that run. Kotlin 2.5 reports a discarded [Result], so call sites use this
 * instead of a bare `runCatching`.
 */
internal inline fun runIgnoringFailure(block: () -> Unit) {
    runCatching(block).onFailure { /* The caller retries at its next run. */ }
}
