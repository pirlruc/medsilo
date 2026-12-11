package com.pirlruc.medsilo.domain.medication

import com.pirlruc.medsilo.domain.medication.MedFixtures.rule
import io.kotest.property.Arb
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ScheduleExpanderTest {
    private val lisbon = ZoneId.of("Europe/Lisbon")
    private val newYork = ZoneId.of("America/New_York")

    private fun day(y: Int, m: Int, d: Int) = LocalDate.of(y, m, d).toEpochDay()

    private fun resolved(date: LocalDate, minute: Int, zone: ZoneId): ZonedDateTime = Instant.ofEpochMilli(ScheduleExpander.resolve(DoseSlot(MedFixtures.SCHED, date.toEpochDay(), minute), zone)).atZone(zone)

    @Test
    fun dailyWeekdaysAndEveryNDaysPickTheRightDays() {
        val daily = rule(times = listOf(900, 480))
        assertEquals(listOf(480, 900), ScheduleExpander.slotsOn(daily, 5).map { it.minute })
        val monday = day(2027, 3, 1)
        val weekdays = rule(pattern = SchedulePattern.Weekdays(setOf(DayOfWeek.MONDAY, DayOfWeek.FRIDAY)))
        assertEquals(DayOfWeek.MONDAY, LocalDate.ofEpochDay(monday).dayOfWeek)
        assertEquals(1, ScheduleExpander.slotsOn(weekdays, monday).size)
        assertEquals(0, ScheduleExpander.slotsOn(weekdays, monday + 1).size)
        assertEquals(1, ScheduleExpander.slotsOn(weekdays, monday + 4).size)
        val every3 = rule(pattern = SchedulePattern.EveryNDays(3, 10))
        assertEquals(listOf(true, false, false, true, true), listOf(10L, 11, 12, 13, 7).map { ScheduleExpander.slotsOn(every3, it).isNotEmpty() })
        assertEquals(0, ScheduleExpander.slotsOn(rule(pattern = SchedulePattern.EveryNDays(0, 0)), 3).size)
    }

    @Test
    fun startAndEndDaysAreInclusive() {
        val r = rule(start = 10, end = 12)
        assertEquals(listOf(false, true, true, true, false), (9L..13L).map { ScheduleExpander.slotsOn(r, it).isNotEmpty() })
        assertEquals(true, ScheduleExpander.slotsOn(rule(start = 10, end = null), 99_999).isNotEmpty())
    }

    @Test
    fun springForwardGapMovesByTheGapLength() {
        val at = resolved(LocalDate.of(2027, 3, 28), 90, lisbon)
        assertEquals("2027-03-28T02:30+01:00[Europe/Lisbon]", at.toString())
        assertEquals("2027-03-28T02:00+01:00[Europe/Lisbon]", resolved(LocalDate.of(2027, 3, 28), 120, lisbon).toString())
    }

    @Test
    fun fallBackOverlapTakesTheEarlierOffsetOnce() {
        val at = resolved(LocalDate.of(2027, 10, 31), 90, lisbon)
        assertEquals("2027-10-31T01:30+01:00[Europe/Lisbon]", at.toString())
        val fires = ScheduleExpander.fires(listOf(rule(times = listOf(90))), at.toInstant().toEpochMilli() - 1, at.toInstant().toEpochMilli() + 3_600_000, lisbon)
        assertEquals(1, fires.size)
    }

    @Test
    fun aSkippedWholeDayCollapsesEverySlotToTheTransition() {
        val apia = ZoneId.of("Pacific/Apia")
        val date = LocalDate.of(2011, 12, 30)
        val transition = apia.rules.getTransition(date.atStartOfDay())!!.instant.toEpochMilli()
        for (minute in listOf(0, 480, 1200, 1439)) {
            assertEquals(transition, ScheduleExpander.resolve(DoseSlot(MedFixtures.SCHED, date.toEpochDay(), minute), apia))
        }
        assertEquals("2011-12-30T10:00:00Z", Instant.ofEpochMilli(transition).toString())
        val next = ScheduleExpander.resolve(DoseSlot(MedFixtures.SCHED, date.toEpochDay() + 1, 480), apia)
        assertTrue(next > transition)
        val before = ScheduleExpander.resolve(DoseSlot(MedFixtures.SCHED, date.toEpochDay() - 1, 480), apia)
        assertTrue(before < transition)
    }

    @Test
    fun halfHourDaylightSavingInLordHowe() {
        val howe = ZoneId.of("Australia/Lord_Howe")
        assertEquals("2027-10-03T02:40+11:00[Australia/Lord_Howe]", resolved(LocalDate.of(2027, 10, 3), 130, howe).toString())
        assertEquals("2027-10-03T02:30+11:00[Australia/Lord_Howe]", resolved(LocalDate.of(2027, 10, 3), 150, howe).toString())
        // Autumn overlap 01:30-02:00 on 2027-04-04 resolves to the earlier offset (+11:00).
        assertEquals("2027-04-04T01:45+11:00[Australia/Lord_Howe]", resolved(LocalDate.of(2027, 4, 4), 105, howe).toString())
    }

    @Test
    fun aZoneChangeMovesTheInstantButNotTheSlot() {
        val slot = DoseSlot(MedFixtures.SCHED, day(2027, 6, 1), 480)
        val a = ScheduleExpander.resolve(slot, lisbon)
        val b = ScheduleExpander.resolve(slot, newYork)
        assertEquals(5 * 3_600_000L, b - a)
        val rules = listOf(rule(times = listOf(480)))
        val after = a - 3_600_000
        val inLisbon = ScheduleExpander.nextFires(rules, after, lisbon, 3)
        val inNewYork = ScheduleExpander.nextFires(rules, after, newYork, 3)
        assertEquals(slot, inLisbon.first().slot)
        assertEquals(a, inLisbon.first().instantMs)
        assertEquals(slot, inNewYork.first().slot)
        assertEquals(b, inNewYork.first().instantMs)
    }

    @Test
    fun nextFiresRespectsLimitOrderAndEmptyCases() {
        val rules = listOf(rule(times = listOf(480, 1200)), rule(id = MedFixtures.SCHED2, times = listOf(600)))
        val fires = ScheduleExpander.nextFires(rules, 0, lisbon, 7)
        assertEquals(7, fires.size)
        assertEquals(fires.sortedBy { it.instantMs }, fires)
        assertEquals(emptyList<FireInstant>(), ScheduleExpander.nextFires(rules, 0, lisbon, 0))
        assertEquals(emptyList<FireInstant>(), ScheduleExpander.nextFires(emptyList(), 0, lisbon, 3))
        assertEquals(emptyList<FireInstant>(), ScheduleExpander.nextFires(listOf(rule(end = 1)), 10 * 86_400_000L, lisbon, 3))
        assertEquals(emptyList<FireInstant>(), ScheduleExpander.fires(rules, 5, 5, lisbon))
        assertEquals(emptyList<FireInstant>(), ScheduleExpander.fires(emptyList(), 5, 500, lisbon))
    }

    @Test
    fun firesCoversAWindowOnly() {
        val rules = listOf(rule(times = listOf(480)))
        val start = ScheduleExpander.resolve(DoseSlot(MedFixtures.SCHED, 20_000, 480), lisbon)
        val window = ScheduleExpander.fires(rules, start - 1, start + 2 * 86_400_000L, lisbon)
        assertEquals(listOf(20_000L, 20_001L, 20_002L), window.map { it.slot.epochDay })
    }

    @Test
    fun outOfRangeSlotsDoNotThrow() {
        ScheduleExpander.resolve(DoseSlot("x", Long.MAX_VALUE, Int.MAX_VALUE), lisbon)
        ScheduleExpander.resolve(DoseSlot("x", Long.MIN_VALUE, -5), lisbon)
    }

    @Test
    fun randomZonesAndDatesKeepFiresOrderedAndUnique() {
        val zones = listOf("Europe/Lisbon", "America/New_York", "Australia/Lord_Howe", "Pacific/Apia", "Asia/Kolkata", "America/Sao_Paulo")
        runBlocking {
            checkAll(Arb.element(zones), Arb.long(0L..4_100_000_000_000L), Arb.int(1..30)) { zoneId, after, limit ->
                val zone = ZoneId.of(zoneId)
                val rules = listOf(rule(times = listOf(30, 480, 1380), pattern = SchedulePattern.EveryNDays(2, 3)))
                val fires = ScheduleExpander.nextFires(rules, after, zone, limit)
                assertEquals(limit, fires.size)
                assertTrue(fires.all { it.instantMs > after })
                assertEquals(fires.sortedBy { it.instantMs }, fires)
                assertEquals(fires.size, fires.map { it.slot }.toSet().size)
                for (f in fires) {
                    val wall = Instant.ofEpochMilli(f.instantMs).atZone(zone)
                    val planned = LocalDate.ofEpochDay(f.slot.epochDay).atStartOfDay().plusMinutes(f.slot.minute.toLong())
                    val gapShifted = zone.rules.getValidOffsets(planned).isEmpty()
                    if (!gapShifted) assertEquals(planned, wall.toLocalDateTime())
                }
            }
        }
    }
}
