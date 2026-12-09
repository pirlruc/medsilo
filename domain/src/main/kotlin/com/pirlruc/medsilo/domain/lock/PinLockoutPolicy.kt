package com.pirlruc.medsilo.domain.lock

/**
 * Cooldown after repeated failed PIN or recovery attempts.
 *
 * Five failures start a 30-second lockout that doubles on each further failure,
 * capped at 15 minutes. Success clears the counter in the store, not here.
 */
object PinLockoutPolicy {
    /** Consecutive failures allowed before the first cooldown. */
    const val ATTEMPTS_BEFORE_LOCKOUT: Int = 5

    /** First cooldown after [ATTEMPTS_BEFORE_LOCKOUT] failures, in milliseconds. */
    const val INITIAL_LOCKOUT_MS: Long = 30_000L

    /** Maximum cooldown, in milliseconds. */
    const val MAX_LOCKOUT_MS: Long = 15 * 60 * 1000L

    /**
     * Cooldown length after [failedAttempts] consecutive failures.
     * Zero before [ATTEMPTS_BEFORE_LOCKOUT].
     */
    fun lockoutMs(failedAttempts: Int): Long {
        if (failedAttempts < ATTEMPTS_BEFORE_LOCKOUT) return 0L
        val shift = (failedAttempts - ATTEMPTS_BEFORE_LOCKOUT).coerceAtMost(16)
        return (INITIAL_LOCKOUT_MS shl shift).coerceAtMost(MAX_LOCKOUT_MS)
    }

    /** Remaining cooldown at [nowMs]; zero when not locked out. */
    fun remainingMs(nowMs: Long, lockoutUntilMs: Long): Long = (lockoutUntilMs - nowMs).coerceAtLeast(0L)

    /**
     * Remaining cooldown that does not shrink when the wall clock jumps.
     *
     * On the same [lockBoot], the longer of the wall-clock remainder and the
     * elapsed-realtime remainder wins. A new boot count falls back to the wall
     * clock because elapsed realtime reset.
     */
    fun remainingMs(nowWallMs: Long, untilWallMs: Long, nowElapsedMs: Long, untilElapsedMs: Long, nowBoot: Int, lockBoot: Int): Long {
        val wall = remainingMs(nowWallMs, untilWallMs)
        if (lockBoot < 0 || nowBoot != lockBoot) return wall
        val elapsed = (untilElapsedMs - nowElapsedMs).coerceAtLeast(0L)
        return maxOf(wall, elapsed)
    }
}
