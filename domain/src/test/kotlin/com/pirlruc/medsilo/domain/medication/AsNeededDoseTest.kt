package com.pirlruc.medsilo.domain.medication

import java.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class AsNeededDoseTest {
    private fun dose(at: String, zone: String) = AsNeededDose(MedFixtures.LOG, MedFixtures.MED, Instant.parse(at).toEpochMilli(), zone, null, 0)

    @Test
    fun theLocalDayAndMinuteAreThoseOfTheZoneItWasTakenIn() {
        val lisbonWinter = dose("2027-01-15T23:30:00Z", "Europe/Lisbon")
        val auckland = dose("2027-01-15T23:30:00Z", "Pacific/Auckland")
        assertEquals(23 * 60 + 30, lisbonWinter.localMinute())
        assertEquals(12 * 60 + 30, auckland.localMinute())
        assertEquals(lisbonWinter.localDay() + 1, auckland.localDay())
    }
}
