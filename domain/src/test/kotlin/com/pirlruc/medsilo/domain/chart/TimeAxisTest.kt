package com.pirlruc.medsilo.domain.chart

import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import java.time.DayOfWeek
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TimeAxisTest {
    private fun day(y: Int, m: Int, d: Int) = LocalDate.of(y, m, d).toEpochDay()

    private fun dates(ticks: List<Long>) = ticks.map(LocalDate::ofEpochDay)

    @Test
    fun dailyTicksCrossTheSpringDstChangeWithoutAGapOrRepeat() {
        // Europe clocks go forward on 2026-03-29 and back on 2026-10-25; local calendar days never skip or repeat.
        val ticks = TimeAxis.ticks(day(2026, 3, 27), day(2026, 3, 31), 10)
        assertEquals(listOf(27, 28, 29, 30, 31), dates(ticks).map { it.dayOfMonth })
        val autumn = TimeAxis.ticks(day(2026, 10, 23), day(2026, 10, 27), 10)
        assertEquals(listOf(23, 24, 25, 26, 27), dates(autumn).map { it.dayOfMonth })
    }

    @Test
    fun weeklyTicksCrossTheYearBoundaryOnMondays() {
        val ticks = dates(TimeAxis.ticks(day(2026, 12, 25), day(2027, 1, 8), 5))
        assertEquals(listOf(LocalDate.of(2026, 12, 28), LocalDate.of(2027, 1, 4)), ticks)
        assertTrue(ticks.all { it.dayOfWeek == DayOfWeek.MONDAY })
    }

    @Test
    fun fortnightlyTicksAreEveryOtherMonday() {
        val ticks = dates(TimeAxis.ticks(day(2026, 1, 1), day(2026, 3, 1), 5))
        assertTrue(ticks.size in 3..5)
        assertTrue(ticks.all { it.dayOfWeek == DayOfWeek.MONDAY })
        assertEquals(setOf(14L), ticks.zipWithNext { a, b -> b.toEpochDay() - a.toEpochDay() }.toSet())
    }

    @Test
    fun monthQuarterAndHalfYearTicks() {
        val months = dates(TimeAxis.ticks(day(2026, 1, 1), day(2026, 12, 31), 12))
        assertEquals((1..12).map { LocalDate.of(2026, it, 1) }, months)
        val quarters = dates(TimeAxis.ticks(day(2026, 1, 1), day(2026, 12, 31), 5))
        assertEquals(listOf(1, 4, 7, 10), quarters.map { it.monthValue })
        val halves = dates(TimeAxis.ticks(day(2026, 1, 1), day(2026, 12, 31), 2))
        assertEquals(listOf(1, 7), halves.map { it.monthValue })
        val acrossYears = dates(TimeAxis.ticks(day(2026, 10, 2), day(2027, 4, 20), 8))
        assertEquals(listOf(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 12, 1), LocalDate.of(2027, 1, 1), LocalDate.of(2027, 2, 1), LocalDate.of(2027, 3, 1), LocalDate.of(2027, 4, 1)), acrossYears)
    }

    @Test
    fun yearTicksIncludingNegativeYears() {
        val years = dates(TimeAxis.ticks(day(2000, 1, 1), day(2026, 6, 1), 6))
        assertEquals(listOf(2000, 2005, 2010, 2015, 2020, 2025), years.map { it.year })
        assertEquals(listOf(2000, 2001, 2002), dates(TimeAxis.ticks(day(2000, 1, 1), day(2002, 1, 1), 3)).map { it.year })
        assertEquals(listOf(2001, 2002), dates(TimeAxis.ticks(day(2000, 6, 1), day(2002, 6, 1), 2)).map { it.year })
        val ancient = TimeAxis.ticks(-1_000_000, 1_000_000, 4)
        assertTrue(ancient.isNotEmpty() && ancient.size <= 4)
    }

    @Test
    fun degenerateInputs() {
        val d = day(2026, 5, 17)
        assertEquals(listOf(d), TimeAxis.ticks(d, d, 5))
        assertEquals(TimeAxis.ticks(d, d + 3, 5), TimeAxis.ticks(d + 3, d, 5))
        assertEquals(emptyList<Long>(), TimeAxis.ticks(d, d + 3, 0))
        assertEquals(listOf(d), TimeAxis.ticks(d, d, 1))
        assertEquals(1, TimeAxis.ticks(Long.MIN_VALUE, Long.MAX_VALUE, 1).size)
    }

    @Test
    fun ticksAreSortedInsideTheRangeAndWithinTheLimit() {
        runBlocking {
            checkAll(Arb.long(-5_000_000L..5_000_000L), Arb.int(0..4000), Arb.int(1..24)) { start, span, limit ->
                val end = start + span
                val ticks = TimeAxis.ticks(start, end, limit)
                assertTrue(ticks.isNotEmpty() && ticks.size <= limit)
                assertEquals(ticks.sorted().distinct(), ticks)
                assertTrue(ticks.all { it in start..end })
            }
        }
    }
}
