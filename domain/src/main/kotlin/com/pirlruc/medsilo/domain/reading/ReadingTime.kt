package com.pirlruc.medsilo.domain.reading

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** An instant and the UTC offset in force then, in seconds. */
data class ReadingInstant(val measuredAt: Instant, val zoneOffsetSec: Int)

/** Turns a wall-clock time with no zone into an instant. Total. */
object ReadingTime {
    /**
     * [local] read in [zone], following [ZonedDateTime.ofLocal]: a time that falls in a spring-forward gap is shifted
     * forward by the length of the gap, and one that occurs twice in an autumn overlap takes the earlier offset.
     */
    fun resolve(local: LocalDateTime, zone: ZoneId): ReadingInstant {
        val zoned = ZonedDateTime.ofLocal(local, zone, null)
        return ReadingInstant(zoned.toInstant(), zoned.offset.totalSeconds)
    }
}
