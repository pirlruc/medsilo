package com.pirlruc.medsilo.domain.appointment

import io.kotest.property.Arb
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AppointmentTimesTest {
    private val lisbon = AppointmentFixtures.lisbon
    private val zones = listOf("Europe/Lisbon", "America/Sao_Paulo", "Australia/Lord_Howe", "Pacific/Chatham", "Asia/Kathmandu", "UTC").map(ZoneId::of)

    private fun at(zone: ZoneId, date: LocalDate, minute: Int, duration: Int = 30) = AppointmentTime.Timed(date, minute, duration, zone)

    @Test
    fun anOrdinaryTimeResolvesToItsInstantAndKeepsItsWallTime() {
        val time = at(lisbon, LocalDate.of(2026, 7, 15), 10 * 60 + 30, 45)
        val resolved = AppointmentTimes.resolve(time)
        assertEquals(Instant.parse("2026-07-15T09:30:00Z").toEpochMilli(), resolved.startUtcMs)
        assertEquals(Instant.parse("2026-07-15T10:15:00Z").toEpochMilli(), resolved.endUtcMs)
        assertFalse(resolved.gapShifted)
        assertFalse(resolved.ambiguous)
        assertEquals(time, resolved.wall)
    }

    @Test
    fun aTimeInTheSpringGapMovesForwardAndTheShiftedWallTimeIsKept() {
        // Lisbon, 2026-03-29: 01:00 jumps to 02:00, so 01:30 does not exist and becomes 02:30.
        val resolved = AppointmentTimes.resolve(at(lisbon, LocalDate.of(2026, 3, 29), 90))
        assertTrue(resolved.gapShifted)
        assertFalse(resolved.ambiguous)
        assertEquals(150, (resolved.wall as AppointmentTime.Timed).minuteOfDay)
        assertEquals(Instant.parse("2026-03-29T01:30:00Z").toEpochMilli(), resolved.startUtcMs)
    }

    @Test
    fun aTimeInTheAutumnOverlapTakesTheEarlierOffset() {
        val resolved = AppointmentTimes.resolve(at(lisbon, LocalDate.of(2026, 10, 25), 90))
        assertTrue(resolved.ambiguous)
        assertFalse(resolved.gapShifted)
        assertEquals(Instant.parse("2026-10-25T00:30:00Z").toEpochMilli(), resolved.startUtcMs)
        assertEquals(90, (resolved.wall as AppointmentTime.Timed).minuteOfDay)
    }

    @Test
    fun aGapThatCrossesMidnightMovesTheDate() {
        // Sao Paulo had midnight gaps until 2018: 2018-11-04 00:00 did not exist (clocks went to 01:00).
        val saoPaulo = ZoneId.of("America/Sao_Paulo")
        val resolved = AppointmentTimes.resolve(at(saoPaulo, LocalDate.of(2018, 11, 4), 0))
        assertTrue(resolved.gapShifted)
        assertEquals(60, (resolved.wall as AppointmentTime.Timed).minuteOfDay)
        // Samoa skipped 2011-12-30 entirely: the date itself moves.
        val apia = AppointmentTimes.resolve(at(ZoneId.of("Pacific/Apia"), LocalDate.of(2011, 12, 30), 600))
        assertTrue(apia.gapShifted)
        assertEquals(LocalDate.of(2011, 12, 31), apia.wall.date)
    }

    @Test
    fun halfHourAndOddOffsetsResolve() {
        val lordHowe = AppointmentTimes.resolve(at(ZoneId.of("Australia/Lord_Howe"), LocalDate.of(2026, 10, 4), 2 * 60 + 15))
        assertTrue(lordHowe.gapShifted)
        assertEquals(2 * 60 + 45, (lordHowe.wall as AppointmentTime.Timed).minuteOfDay)
        val kathmandu = AppointmentTimes.resolve(at(ZoneId.of("Asia/Kathmandu"), LocalDate.of(2026, 1, 1), 0))
        assertEquals(Instant.parse("2025-12-31T18:15:00Z").toEpochMilli(), kathmandu.startUtcMs)
        val chatham = AppointmentTimes.resolve(at(ZoneId.of("Pacific/Chatham"), LocalDate.of(2026, 1, 1), 0))
        assertEquals(Instant.parse("2025-12-31T10:15:00Z").toEpochMilli(), chatham.startUtcMs)
    }

    @Test
    fun anAllDayAppointmentIsUtcMidnightPlusOneDayWhateverItsZone() {
        val date = LocalDate.of(2026, 3, 29)
        zones.forEach { zone ->
            val resolved = AppointmentTimes.resolve(AppointmentTime.AllDay(date, zone))
            assertEquals(date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(), resolved.startUtcMs)
            assertEquals(86_400_000L, resolved.endUtcMs - resolved.startUtcMs)
            assertFalse(resolved.gapShifted)
            assertFalse(resolved.ambiguous)
        }
    }

    @Test
    fun forAnyZoneAndTimeTheWallTimeIsValidStableAndMatchesTheInstant(): Unit = runBlocking {
        checkAll(Arb.element(zones), Arb.long(LocalDate.of(2020, 1, 1).toEpochDay()..LocalDate.of(2032, 12, 31).toEpochDay()), Arb.int(0..1439), Arb.int(5..1440)) { zone, day, minute, duration ->
            val resolved = AppointmentTimes.resolve(at(zone, LocalDate.ofEpochDay(day), minute, duration))
            val wall = resolved.wall as AppointmentTime.Timed
            assertTrue(wall.minuteOfDay in 0..1439)
            assertEquals(duration * 60_000L, resolved.endUtcMs - resolved.startUtcMs)
            // The shifted wall time exists, so resolving it again changes nothing.
            val again = AppointmentTimes.resolve(wall)
            assertFalse(again.gapShifted)
            assertEquals(resolved.startUtcMs, again.startUtcMs)
            val zoned = ZonedDateTime.ofInstant(Instant.ofEpochMilli(resolved.startUtcMs), zone)
            assertEquals(wall.date, zoned.toLocalDate())
            assertEquals(wall.minuteOfDay, zoned.hour * 60 + zoned.minute)
            // A time that is not shifted is the typed time.
            if (!resolved.gapShifted) assertEquals(minute, wall.minuteOfDay)
        }
    }
}
