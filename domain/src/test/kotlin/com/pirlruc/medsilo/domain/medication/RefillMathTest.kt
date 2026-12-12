package com.pirlruc.medsilo.domain.medication

import com.pirlruc.medsilo.domain.medication.MedFixtures.medication
import com.pirlruc.medsilo.domain.medication.MedFixtures.schedule
import com.pirlruc.medsilo.domain.medication.MedFixtures.stock
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll
import java.math.BigDecimal
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RefillMathTest {
    private val zone = ZoneId.of("Europe/Lisbon")
    private val d0 = LocalDate.of(2027, 6, 1).toEpochDay()
    private val base = ScheduleExpander.resolve(DoseSlot("", d0, 0), zone)
    private val med = medication()
    private val b = StockEventKind.BASELINE

    private fun estimate(
        units: String,
        schedules: List<DoseSchedule>,
        events: List<StockEvent> = emptyList(),
        now: Long = base,
        m: Medication = med,
    ): RefillEstimate = RefillMath.estimate(m, schedules, listOf(stock(b, units, base)) + events, now, zone)

    private fun runOut(e: RefillEstimate): Long = (e as RefillEstimate.Lasts).runOutDay

    @Test
    fun stockThatExactlyCoversNDosesLastsToTheNthDay() {
        val e = estimate("3", listOf(schedule(start = d0)))
        assertEquals(d0 + 2, runOut(e))
        e as RefillEstimate.Lasts
        assertEquals(2, e.daysLeft)
        assertEquals(d0 + 2 - 7, e.refillDay)
        assertEquals(BigDecimal("0.000"), e.remainingUnits)
        assertEquals(d0 + 1, runOut(estimate("2.999", listOf(schedule(start = d0)))))
    }

    @Test
    fun fractionalDosesAndSeveralTimesPerDay() {
        val twiceHalf = schedule(start = d0, times = listOf(480, 1200), dose = "0.5")
        val e = estimate("3", listOf(twiceHalf)) as RefillEstimate.Lasts
        assertEquals(d0 + 2, e.runOutDay)
        val partial = estimate("2.75", listOf(twiceHalf)) as RefillEstimate.Lasts
        assertEquals(d0 + 2, partial.runOutDay)
        assertEquals(BigDecimal("0.250"), partial.remainingUnits)
        val mid = estimate("1.25", listOf(twiceHalf)) as RefillEstimate.Lasts
        assertEquals(d0, mid.runOutDay)
        assertEquals(BigDecimal("0.250"), mid.remainingUnits)
    }

    @Test
    fun taperedAndOverlappingRowsUseTheirOwnDateRanges() {
        val old = schedule(id = MedFixtures.SCHED, start = d0, end = d0 + 1, dose = "2")
        val taper = schedule(id = MedFixtures.SCHED2, start = d0 + 2, dose = "1")
        assertEquals(d0 + 2, runOut(estimate("5", listOf(old, taper))))
        assertEquals(d0 + 1, runOut(estimate("4", listOf(old, taper))))
        val morning = schedule(id = MedFixtures.SCHED, start = d0, times = listOf(480), dose = "1")
        val evening = schedule(id = MedFixtures.SCHED2, start = d0, times = listOf(1200), dose = "2")
        // d0: 1 (08:00) then 2 (20:00) = 3; d0+1 morning needs 1 more.
        assertEquals(d0 + 1, runOut(estimate("4", listOf(morning, evening))))
        assertEquals(d0, runOut(estimate("3", listOf(morning, evening))))
    }

    @Test
    fun endBeforeRunOutZeroStockAndEmptySchedules() {
        assertEquals(RefillEstimate.EndsBeforeStockRuns, estimate("100", listOf(schedule(start = d0, end = d0 + 3))))
        assertEquals(RefillEstimate.AlreadyEmpty, estimate("0", listOf(schedule(start = d0))))
        assertEquals(RefillEstimate.AlreadyEmpty, estimate("0.5", listOf(schedule(start = d0))))
        assertEquals(RefillEstimate.NoActiveSchedule, estimate("5", emptyList()))
        assertEquals(RefillEstimate.NoActiveSchedule, estimate("5", listOf(schedule(start = d0 - 9, end = d0 - 5))))
        assertEquals(RefillEstimate.NoActiveSchedule, estimate("5", listOf(schedule().copy(medicationId = "other"))))
        assertEquals(RefillEstimate.BeyondHorizon, estimate("100000", listOf(schedule(start = d0))))
        assertEquals(RefillEstimate.BeyondHorizon, estimate("5", listOf(schedule(start = d0 + 5000))))
    }

    @Test
    fun asNeededHasNoEstimateAndNoStockIsReported() {
        assertEquals(RefillEstimate.AsNeeded, estimate("5", listOf(schedule(start = d0)), m = med.copy(asNeeded = true)))
        assertEquals(RefillEstimate.NoStock, RefillMath.estimate(med, listOf(schedule()), emptyList(), base, zone))
        val refillOnly = listOf(stock(StockEventKind.REFILL, "5", base))
        assertEquals(RefillEstimate.NoStock, RefillMath.estimate(med, listOf(schedule()), refillOnly, base, zone))
    }

    @Test
    fun refillsAndAdjustmentsAfterTheCountAreFolded() {
        val s = listOf(schedule(start = d0))
        val refill = stock(StockEventKind.REFILL, "3", ScheduleExpander.resolve(DoseSlot("", d0 + 1, 0), zone), id = "00000000-0000-4000-8000-0000000000c2")
        assertEquals(d0 + 4, runOut(estimate("2", s, listOf(refill))))
        val minus = stock(StockEventKind.ADJUSTMENT, "-1", ScheduleExpander.resolve(DoseSlot("", d0 + 1, 0), zone), id = "00000000-0000-4000-8000-0000000000c3")
        assertEquals(d0 + 3, runOut(estimate("2", s, listOf(refill, minus))))
        val wipe = stock(StockEventKind.ADJUSTMENT, "-50", base + 1, id = "00000000-0000-4000-8000-0000000000c4")
        assertEquals(RefillEstimate.AlreadyEmpty, estimate("2", s, listOf(wipe)))
    }

    @Test
    fun theLatestBaselineWinsAndOlderEventsAreIgnored() {
        val old = stock(b, "1", base - 10_000, id = "00000000-0000-4000-8000-0000000000c5")
        val oldRefill = stock(StockEventKind.REFILL, "9", base - 5_000, id = "00000000-0000-4000-8000-0000000000c6")
        val other = stock(StockEventKind.REFILL, "9", base + 5, id = "00000000-0000-4000-8000-0000000000c7").copy(medicationId = "other")
        val e = estimate("2", listOf(schedule(start = d0)), listOf(old, oldRefill, other))
        assertEquals(d0 + 1, runOut(e))
        assertNull(StockProjection.baseline(emptyList()))
    }

    @Test
    fun dosesBeforeTheCountAreAlreadyCounted() {
        val countedAfterBreakfast = ScheduleExpander.resolve(DoseSlot("", d0, 600), zone)
        val e = RefillMath.estimate(med, listOf(schedule(start = d0)), listOf(stock(b, "1", countedAfterBreakfast)), base, zone)
        assertEquals(d0 + 1, runOut(e))
    }

    @Test
    fun daysLeftIsNeverNegativeAndTheInstantIsNineLocal() {
        val s = listOf(schedule(start = d0))
        val late = estimate("30", s, now = base + 400L * 86_400_000L) as RefillEstimate.Lasts
        assertEquals(0, late.daysLeft)
        val e = estimate("30", s) as RefillEstimate.Lasts
        assertEquals(d0 + 29, e.runOutDay)
        val at = RefillMath.refillInstantMs(e, zone)
        assertEquals("2027-06-23T09:00+01:00[Europe/Lisbon]", java.time.Instant.ofEpochMilli(at).atZone(zone).toString())
        assertEquals(at, RefillMath.refillInstantMs(e, zone))
    }

    @Test
    fun aRefillDayBeforeTheCountMovesToTheNextNineAm() {
        val e = estimate("3", listOf(schedule(start = d0))) as RefillEstimate.Lasts
        val at = RefillMath.refillInstantMs(e, zone)
        assertEquals("2027-06-01T09:00+01:00[Europe/Lisbon]", java.time.Instant.ofEpochMilli(at).atZone(zone).toString())
        val afterNine = e.copy(baselineAtMs = ScheduleExpander.resolve(DoseSlot("", d0, 600), zone))
        assertEquals("2027-06-02T09:00+01:00[Europe/Lisbon]", java.time.Instant.ofEpochMilli(RefillMath.refillInstantMs(afterNine, zone)).atZone(zone).toString())
    }

    @Test
    fun estimateIsMonotoneInStock() {
        val s = listOf(schedule(start = d0, times = listOf(480, 1200), dose = "1.5"))
        runBlocking {
            checkAll(Arb.int(3..400), Arb.int(0..200)) { half, extra ->
                val low = estimate(BigDecimal(half).divide(BigDecimal(2)).toPlainString(), s)
                val high = estimate(BigDecimal(half + extra).divide(BigDecimal(2)).toPlainString(), s)
                if (low is RefillEstimate.Lasts && high is RefillEstimate.Lasts) assertTrue(low.runOutDay <= high.runOutDay)
            }
        }
    }
}
