package com.pirlruc.medsilo.domain.lock

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class PinLockoutPolicyTest {
    @Test
    fun noLockoutBeforeThreshold() {
        assertEquals(0L, PinLockoutPolicy.lockoutMs(0))
        assertEquals(0L, PinLockoutPolicy.lockoutMs(PinLockoutPolicy.ATTEMPTS_BEFORE_LOCKOUT - 1))
        assertEquals(0L, PinLockoutPolicy.remainingMs(10L, 10L))
        assertEquals(0L, PinLockoutPolicy.remainingMs(11L, 10L))
    }

    @Test
    fun doublesAfterThresholdUntilCap() {
        assertEquals(PinLockoutPolicy.INITIAL_LOCKOUT_MS, PinLockoutPolicy.lockoutMs(5))
        assertEquals(60_000L, PinLockoutPolicy.lockoutMs(6))
        assertEquals(120_000L, PinLockoutPolicy.lockoutMs(7))
        assertEquals(PinLockoutPolicy.MAX_LOCKOUT_MS, PinLockoutPolicy.lockoutMs(20))
        assertEquals(1_000L, PinLockoutPolicy.remainingMs(9_000L, 10_000L))
    }

    @Test
    fun remainingTakesTheLongerClockOnTheSameBoot() {
        // Wall clock rolled back: elapsed realtime keeps the longer cooldown.
        assertEquals(5_000L, PinLockoutPolicy.remainingMs(100L, 100L, 1_000L, 6_000L, 3, 3))
        // Wall clock longer than elapsed.
        assertEquals(9_000L, PinLockoutPolicy.remainingMs(1_000L, 10_000L, 5_000L, 6_000L, 3, 3))
        // Elapsed already passed.
        assertEquals(0L, PinLockoutPolicy.remainingMs(100L, 100L, 9_000L, 6_000L, 3, 3))
        // New boot: elapsed realtime reset, wall clock only.
        assertEquals(0L, PinLockoutPolicy.remainingMs(100L, 100L, 1_000L, 6_000L, 4, 3))
        // Lock recorded without a boot count.
        assertEquals(50L, PinLockoutPolicy.remainingMs(50L, 100L, 1_000L, 6_000L, 3, -1))
    }
}
