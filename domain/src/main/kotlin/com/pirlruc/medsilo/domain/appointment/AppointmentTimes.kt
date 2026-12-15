package com.pirlruc.medsilo.domain.appointment

import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.ZonedDateTime

/**
 * An appointment's instants. [startUtcMs] and [endUtcMs] are epoch milliseconds; [wall] is the time as it will be
 * stored (after a gap, the shifted wall time). [gapShifted] is true when the typed time does not exist in the zone;
 * [ambiguous] when it happens twice (the earlier one is used).
 */
data class ResolvedTime(
    val startUtcMs: Long,
    val endUtcMs: Long,
    val gapShifted: Boolean,
    val ambiguous: Boolean,
    val wall: AppointmentTime,
)

/** Wall-clock to instant conversion. Pure and total for every valid time. */
object AppointmentTimes {
    private const val MINUTES_PER_HOUR = 60
    private const val MS_PER_MINUTE = 60_000L
    private const val MS_PER_DAY = 86_400_000L

    /**
     * Resolves [time] with [ZonedDateTime.ofLocal]. A time inside a spring-forward gap moves forward by the gap
     * (02:30 becomes 03:30), and [ResolvedTime.wall] holds the moved time so the list and the calendar agree. An
     * overlap takes the earlier offset. A timed appointment lasts its duration in real time. An all-day appointment
     * is UTC midnight of its date plus one day, whatever its zone.
     */
    fun resolve(time: AppointmentTime): ResolvedTime = when (time) {
        is AppointmentTime.AllDay -> {
            val start = time.date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            ResolvedTime(start, start + MS_PER_DAY, gapShifted = false, ambiguous = false, wall = time)
        }
        is AppointmentTime.Timed -> resolveTimed(time)
    }

    private fun resolveTimed(time: AppointmentTime.Timed): ResolvedTime {
        val local = time.date.atTime(time.minuteOfDay / MINUTES_PER_HOUR, time.minuteOfDay % MINUTES_PER_HOUR)
        val offsets = time.zone.rules.getValidOffsets(local).size
        val zoned = ZonedDateTime.ofLocal(local, time.zone, null)
        val start = zoned.toInstant().toEpochMilli()
        val wall = wallOf(zoned.toLocalDateTime(), time)
        return ResolvedTime(start, start + time.durationMinutes * MS_PER_MINUTE, offsets == 0, offsets == 2, wall)
    }

    private fun wallOf(local: LocalDateTime, time: AppointmentTime.Timed): AppointmentTime.Timed =
        time.copy(date = local.toLocalDate(), minuteOfDay = local.hour * MINUTES_PER_HOUR + local.minute)
}
