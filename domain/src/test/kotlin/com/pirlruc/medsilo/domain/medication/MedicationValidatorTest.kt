package com.pirlruc.medsilo.domain.medication

import com.pirlruc.medsilo.domain.medication.MedFixtures.log
import com.pirlruc.medsilo.domain.medication.MedFixtures.medication
import com.pirlruc.medsilo.domain.medication.MedFixtures.schedule
import com.pirlruc.medsilo.domain.medication.MedFixtures.stock
import java.math.BigDecimal
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MedicationValidatorTest {
    @Test
    fun validMedicationHasNoIssues() {
        assertEquals(emptySet<MedicationIssue>(), MedicationValidator.check(medication()))
        assertEquals(7, medication().refillLeadDays)
    }

    @Test
    fun medicationFieldsAreChecked() {
        val bad = medication().copy(id = "x", label = " ", doseUnitsText = "a".repeat(25), refillLeadDays = 31)
        assertEquals(
            setOf(
                MedicationIssue.ID_INVALID,
                MedicationIssue.LABEL_INVALID,
                MedicationIssue.UNIT_TEXT_INVALID,
                MedicationIssue.LEAD_DAYS_OUT_OF_RANGE,
            ),
            MedicationValidator.check(bad),
        )
        assertTrue(MedicationIssue.LEAD_DAYS_OUT_OF_RANGE in MedicationValidator.check(medication().copy(refillLeadDays = 0)))
        assertTrue(MedicationIssue.LABEL_INVALID in MedicationValidator.check(medication().copy(label = "a\nb")))
        assertTrue(MedicationIssue.LABEL_INVALID in MedicationValidator.check(medication().copy(label = "")))
    }

    @Test
    fun uuidMustBeCanonicalLowerCase() {
        assertTrue(MedicationValidator.isUuid(MedFixtures.MED))
        assertFalse(MedicationValidator.isUuid("1-1-1-1-1"))
        assertFalse(MedicationValidator.isUuid("00000000-0000-4000-8000-00000000000A"))
        assertFalse(MedicationValidator.isUuid(""))
    }

    @Test
    fun scheduleChecksTimesPatternRangeAndDose() {
        assertEquals(emptySet<MedicationIssue>(), MedicationValidator.check(schedule(times = listOf(0, 1439))))
        assertTrue(MedicationIssue.TIMES_INVALID in MedicationValidator.check(schedule(times = emptyList())))
        assertTrue(MedicationIssue.TIMES_INVALID in MedicationValidator.check(schedule(times = listOf(480, 480))))
        assertTrue(MedicationIssue.TIMES_INVALID in MedicationValidator.check(schedule(times = listOf(600, 480))))
        assertTrue(MedicationIssue.TIMES_INVALID in MedicationValidator.check(schedule(times = listOf(1440))))
        assertTrue(MedicationIssue.TIMES_INVALID in MedicationValidator.check(schedule(times = (0..12).map { it * 10 })))
        assertTrue(MedicationIssue.PATTERN_INVALID in MedicationValidator.check(schedule(pattern = SchedulePattern.Weekdays(emptySet()))))
        assertEquals(
            emptySet<MedicationIssue>(),
            MedicationValidator.check(schedule(pattern = SchedulePattern.Weekdays(setOf(DayOfWeek.MONDAY)))),
        )
        assertTrue(MedicationIssue.PATTERN_INVALID in MedicationValidator.check(schedule(pattern = SchedulePattern.EveryNDays(1, 0))))
        assertTrue(MedicationIssue.PATTERN_INVALID in MedicationValidator.check(schedule(pattern = SchedulePattern.EveryNDays(61, 0))))
        assertEquals(emptySet<MedicationIssue>(), MedicationValidator.check(schedule(pattern = SchedulePattern.EveryNDays(2, 0))))
        assertTrue(MedicationIssue.DATE_RANGE_INVALID in MedicationValidator.check(schedule(start = 5, end = 4)))
        assertEquals(emptySet<MedicationIssue>(), MedicationValidator.check(schedule(start = 5, end = 5)))
        assertTrue(MedicationIssue.ID_INVALID in MedicationValidator.check(schedule(id = "nope")))
        assertTrue(MedicationIssue.MEDICATION_ID_INVALID in MedicationValidator.check(schedule().copy(medicationId = "nope")))
    }

    @Test
    fun doseSizeIsPositiveWithBoundedScale() {
        assertEquals(emptySet<MedicationIssue>(), MedicationValidator.check(schedule(dose = "0.5")))
        assertEquals(emptySet<MedicationIssue>(), MedicationValidator.check(schedule(dose = "0.500")))
        for (bad in listOf("0", "-1", "0.0001", "1000.001")) {
            assertTrue(MedicationIssue.DOSE_UNITS_INVALID in MedicationValidator.check(schedule(dose = bad)), bad)
        }
        assertEquals(emptySet<MedicationIssue>(), MedicationValidator.check(schedule(dose = "1000")))
    }

    @Test
    fun doseLogChecksSlotZoneAndTimes() {
        assertEquals(emptySet<MedicationIssue>(), MedicationValidator.check(log()))
        val bad = log().copy(slot = DoseSlot("x", 1, 1440), zoneId = "Mars/Base", loggedAtMs = -1)
        assertEquals(
            setOf(MedicationIssue.SLOT_INVALID, MedicationIssue.ZONE_INVALID, MedicationIssue.TIME_INVALID),
            MedicationValidator.check(bad),
        )
        assertTrue(MedicationIssue.ID_INVALID in MedicationValidator.check(log(id = "x")))
        assertTrue(MedicationIssue.MEDICATION_ID_INVALID in MedicationValidator.check(log().copy(medicationId = "x")))
        assertTrue(MedicationIssue.TIME_INVALID in MedicationValidator.check(log().copy(schedUtcMs = -1)))
        assertFalse(MedicationValidator.zoneValid("A|B"))
        assertFalse(MedicationValidator.zoneValid(""))
        assertTrue(MedicationValidator.zoneValid("Pacific/Apia"))
    }

    @Test
    fun stockEventSignsFollowTheKind() {
        val b = StockEventKind.BASELINE
        val r = StockEventKind.REFILL
        val a = StockEventKind.ADJUSTMENT
        assertEquals(emptySet<MedicationIssue>(), MedicationValidator.check(stock(b, "0", 1)))
        assertTrue(MedicationIssue.UNITS_INVALID in MedicationValidator.check(stock(b, "-1", 1)))
        assertTrue(MedicationIssue.UNITS_INVALID in MedicationValidator.check(stock(r, "0", 1)))
        assertEquals(emptySet<MedicationIssue>(), MedicationValidator.check(stock(r, "30", 1)))
        assertEquals(emptySet<MedicationIssue>(), MedicationValidator.check(stock(a, "-2.5", 1)))
        assertTrue(MedicationIssue.UNITS_INVALID in MedicationValidator.check(stock(a, "0", 1)))
        assertTrue(MedicationIssue.UNITS_INVALID in MedicationValidator.check(stock(r, "0.0001", 1)))
        assertTrue(MedicationIssue.UNITS_INVALID in MedicationValidator.check(stock(r, "1000001", 1)))
        assertTrue(MedicationIssue.TIME_INVALID in MedicationValidator.check(stock(r, "1", -1)))
        assertTrue(MedicationIssue.ID_INVALID in MedicationValidator.check(stock(r, "1", 1, id = "x")))
        assertTrue(MedicationIssue.MEDICATION_ID_INVALID in MedicationValidator.check(stock(r, "1", 1).copy(medicationId = "x")))
        assertEquals(BigDecimal("30"), stock(r, "30", 1).units)
    }

    private val now = 1_800_000_000_000L // 2027-01-15T08:00:00Z
    private val lisbon = "Europe/Lisbon"

    private fun dose(takenAt: Long = now, units: String? = null, zone: String = lisbon): AsNeededDose = AsNeededDose(MedFixtures.LOG, MedFixtures.MED, takenAt, zone, units?.let(::BigDecimal), now)

    private fun startOfYesterday(): Long {
        val zone = ZoneId.of(lisbon)
        return Instant.ofEpochMilli(now).atZone(zone).toLocalDate().minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    }

    @Test
    fun asNeededDoseAcceptsNowYesterdayNoAmountAndASmallAmount() {
        assertEquals(emptySet<MedicationIssue>(), MedicationValidator.check(dose(), now))
        assertEquals(emptySet<MedicationIssue>(), MedicationValidator.check(dose(startOfYesterday()), now))
        assertEquals(emptySet<MedicationIssue>(), MedicationValidator.check(dose(now + 60_000), now))
        assertEquals(emptySet<MedicationIssue>(), MedicationValidator.check(dose(units = "0.001"), now))
        assertEquals(emptySet<MedicationIssue>(), MedicationValidator.check(dose(units = "1000"), now))
        assertEquals(emptySet<MedicationIssue>(), MedicationValidator.check(dose(units = null), now))
    }

    @Test
    fun asNeededDoseRefusesTheFutureTwoDaysAgoAndBadAmounts() {
        val time = setOf(MedicationIssue.TIME_INVALID)
        val units = setOf(MedicationIssue.UNITS_INVALID)
        assertEquals(time, MedicationValidator.check(dose(now + 61_000), now))
        assertEquals(time, MedicationValidator.check(dose(startOfYesterday() - 1), now))
        assertEquals(time, MedicationValidator.check(dose(now - 2 * 86_400_000L), now))
        assertEquals(time, MedicationValidator.check(dose(-1), now))
        assertEquals(time, MedicationValidator.check(dose().copy(loggedAtMs = -1), now))
        assertEquals(units, MedicationValidator.check(dose(units = "0"), now))
        assertEquals(units, MedicationValidator.check(dose(units = "-1"), now))
        assertEquals(units, MedicationValidator.check(dose(units = "1000.0001"), now))
        assertEquals(units, MedicationValidator.check(dose(units = "0.0001"), now))
        assertEquals(units, MedicationValidator.check(dose(units = "1000.5"), now))
    }

    @Test
    fun asNeededDoseChecksIdsAndZone() {
        val bad = dose(zone = "Mars/Base").copy(id = "x", medicationId = "y")
        assertEquals(
            setOf(MedicationIssue.ID_INVALID, MedicationIssue.MEDICATION_ID_INVALID, MedicationIssue.ZONE_INVALID),
            MedicationValidator.check(bad, now),
        )
    }
}
