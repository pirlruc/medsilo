package com.pirlruc.medsilo.domain.reading

import io.kotest.property.Arb
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ReadingTimeTest {
    private val lisbon = ZoneId.of("Europe/Lisbon")

    @Test
    fun anOrdinaryTimeKeepsItsOffset() {
        val winter = ReadingTime.resolve(LocalDateTime.of(2026, 1, 15, 10, 30), lisbon)
        assertEquals(Instant.parse("2026-01-15T10:30:00Z"), winter.measuredAt)
        assertEquals(0, winter.zoneOffsetSec)
        val summer = ReadingTime.resolve(LocalDateTime.of(2026, 7, 15, 10, 30), lisbon)
        assertEquals(Instant.parse("2026-07-15T09:30:00Z"), summer.measuredAt)
        assertEquals(3600, summer.zoneOffsetSec)
    }

    @Test
    fun aTimeInTheSpringGapIsShiftedForward() {
        // Lisbon: 2026-03-29 01:00 local does not exist; clocks jump from 01:00 to 02:00.
        val r = ReadingTime.resolve(LocalDateTime.of(2026, 3, 29, 1, 30), lisbon)
        assertEquals(Instant.parse("2026-03-29T01:30:00Z"), r.measuredAt)
        assertEquals(3600, r.zoneOffsetSec)
    }

    @Test
    fun aTimeInTheAutumnOverlapTakesTheEarlierOffset() {
        // Lisbon: 2026-10-25 01:30 local happens twice (+1 then +0); the earlier is +1.
        val r = ReadingTime.resolve(LocalDateTime.of(2026, 10, 25, 1, 30), lisbon)
        assertEquals(Instant.parse("2026-10-25T00:30:00Z"), r.measuredAt)
        assertEquals(3600, r.zoneOffsetSec)
        val after = ReadingTime.resolve(LocalDateTime.of(2026, 10, 25, 2, 30), lisbon)
        assertEquals(0, after.zoneOffsetSec)
    }

    @Test
    fun theLocalTimeRoundTripsExceptInsideAGap() {
        val zones = listOf("Europe/Lisbon", "America/New_York", "Asia/Kolkata", "Australia/Lord_Howe", "UTC").map(ZoneId::of)
        runBlocking {
            checkAll(Arb.long(1_500_000_000L..1_900_000_000L), Arb.element(zones)) { seconds, zone ->
                val local = LocalDateTime.ofEpochSecond(seconds, 0, ZoneOffset.UTC)
                val r = ReadingTime.resolve(local, zone)
                val back = LocalDateTime.ofEpochSecond(r.measuredAt.epochSecond + r.zoneOffsetSec, 0, ZoneOffset.UTC)
                val gap = zone.rules.getValidOffsets(local).isEmpty()
                if (!gap) assertEquals(local, back)
                assertEquals(zone.rules.getOffset(r.measuredAt).totalSeconds, r.zoneOffsetSec)
            }
        }
    }

    @Test
    fun aKeyBuiltFromTheLocalTimeDoesNotDependOnTheZone() {
        val local = LocalDateTime.of(2026, 6, 1, 8, 15)
        val keys = listOf("Europe/Lisbon", "Asia/Tokyo", "UTC").map { zone ->
            ReadingTime.resolve(local, ZoneId.of(zone))
            "lv:serial:1:$local"
        }
        assertEquals(1, keys.toSet().size)
    }
}
