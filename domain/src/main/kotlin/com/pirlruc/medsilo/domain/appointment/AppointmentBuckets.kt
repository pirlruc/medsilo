package com.pirlruc.medsilo.domain.appointment

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Appointments split around "now". [upcoming] is soonest first; [past] is most recent first. */
data class AppointmentBuckets(val upcoming: List<Appointment>, val past: List<Appointment>) {
    companion object {
        /**
         * Splits [list] at [now]. A timed appointment is upcoming until its resolved end has passed, so one in
         * progress is still upcoming. An all-day one is upcoming while its date is today or later in [deviceZone],
         * whatever zone it was made in. Cancelled appointments stay in their bucket. Ties break by id, so the order
         * is the same for any input order.
         */
        fun split(list: List<Appointment>, now: Instant, deviceZone: ZoneId): AppointmentBuckets {
            val today = now.atZone(deviceZone).toLocalDate()
            val keyed = list.map { it to sortKey(it, deviceZone) }
            val (upcoming, past) = keyed.partition { (appointment, _) -> isUpcoming(appointment, now, today) }
            val order = compareBy<Pair<Appointment, Long>>({ it.second }, { it.first.id })
            return AppointmentBuckets(
                upcoming.sortedWith(order).map { it.first },
                past.sortedWith(order.reversed()).map { it.first },
            )
        }

        private fun isUpcoming(appointment: Appointment, now: Instant, today: LocalDate): Boolean = when (val time = appointment.time) {
            is AppointmentTime.AllDay -> time.date >= today
            is AppointmentTime.Timed -> AppointmentTimes.resolve(time).endUtcMs > now.toEpochMilli()
        }

        /** Where the appointment sits on the timeline: its start, or the start of its date in the device zone. */
        private fun sortKey(appointment: Appointment, deviceZone: ZoneId): Long = when (val time = appointment.time) {
            is AppointmentTime.AllDay -> time.date.atStartOfDay(deviceZone).toInstant().toEpochMilli()
            is AppointmentTime.Timed -> AppointmentTimes.resolve(time).startUtcMs
        }
    }
}
