package com.pirlruc.medsilo.domain.appointment

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class CalendarAccessRulesTest {
    private fun gate(
        enabled: Boolean = true,
        granted: Boolean = true,
        chosen: Boolean = true,
        provider: () -> Boolean = { true },
        fingerprint: () -> Boolean = { true },
    ) = CalendarAccessRules.gate(enabled, granted, chosen, provider, fingerprint)

    @Test
    fun theFirstFailingReasonWins() {
        assertEquals(DirectGate.OPEN, gate())
        assertEquals(DirectGate.DIRECT_OFF, gate(enabled = false, granted = false, chosen = false))
        assertEquals(DirectGate.ACCESS_OFF, gate(granted = false, chosen = false))
        assertEquals(DirectGate.NO_PROVIDER, gate(chosen = false, provider = { false }))
        assertEquals(DirectGate.NO_CALENDAR, gate(chosen = false, fingerprint = { false }))
        assertEquals(DirectGate.CALENDAR_CHANGED, gate(fingerprint = { false }))
    }

    @Test
    fun theProviderIsNotAskedWhileTheSettingOrThePermissionIsOff() {
        var calls = 0
        val counting = { calls++ >= 0 }
        gate(enabled = false, provider = counting, fingerprint = counting)
        gate(granted = false, provider = counting, fingerprint = counting)
        assertEquals(0, calls)
        gate(provider = { false }, fingerprint = counting)
        assertEquals(0, calls)
        gate(chosen = false, fingerprint = counting)
        assertEquals(0, calls)
    }

    @Test
    fun thePermissionIsBlockedAfterTwoDenials() {
        assertEquals(PermissionAsk.ON, CalendarAccessRules.ask(granted = true, denials = 5))
        assertEquals(PermissionAsk.ASK, CalendarAccessRules.ask(granted = false, denials = 0))
        assertEquals(PermissionAsk.ASK, CalendarAccessRules.ask(granted = false, denials = 1))
        assertEquals(PermissionAsk.BLOCKED, CalendarAccessRules.ask(granted = false, denials = CalendarAccessRules.DENIALS_BEFORE_BLOCKED))
    }
}
