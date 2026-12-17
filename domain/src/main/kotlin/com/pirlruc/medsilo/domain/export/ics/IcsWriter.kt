package com.pirlruc.medsilo.domain.export.ics

import com.pirlruc.medsilo.domain.appointment.Appointment
import com.pirlruc.medsilo.domain.appointment.AppointmentStatus
import com.pirlruc.medsilo.domain.appointment.AppointmentTime
import com.pirlruc.medsilo.domain.appointment.AppointmentTimes
import com.pirlruc.medsilo.domain.appointment.EventText
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * Writes one appointment as an RFC 5545 calendar with a single event.
 *
 * - Timed events use UTC; all-day events use `VALUE=DATE` with the next day as the end. No `TZID`, so no `VTIMEZONE`.
 * - `UID` is the appointment's [Appointment.icsUid], never the id a calendar event carries. `SEQUENCE` is its revision.
 * - `CLASS:PRIVATE`, `TRANSP:OPAQUE`. There is never a `VALARM`: a file carries no reminder.
 * - `LOCATION` and `DESCRIPTION` appear only when [EventText] has them, and there is no person name anywhere.
 * - Lines are CRLF-ended, folded at 75 octets on UTF-8 boundaries, and the output has no byte-order mark.
 *
 * [clock] gives the current time in epoch milliseconds and sets `DTSTAMP`. Nothing is parsed in production.
 */
class IcsWriter(private val clock: () -> Long) {
    /**
     * The `.ics` bytes for [appointment] with [text]. A cancelled appointment cannot be exported.
     * @throws IllegalArgumentException when [appointment] is cancelled.
     */
    fun write(appointment: Appointment, text: EventText): ByteArray {
        require(appointment.status == AppointmentStatus.PLANNED) { "A cancelled appointment cannot be exported." }
        val lines = buildList {
            add("BEGIN:VCALENDAR")
            add("VERSION:2.0")
            add("PRODID:$PRODID")
            add("CALSCALE:GREGORIAN")
            add("METHOD:PUBLISH")
            add("BEGIN:VEVENT")
            add("UID:${IcsText.escape(appointment.icsUid)}")
            add("DTSTAMP:${stamp(clock())}")
            add("SEQUENCE:${appointment.revision}")
            addAll(times(appointment.time))
            add("SUMMARY:${IcsText.escape(text.title)}")
            text.location?.let { add("LOCATION:${IcsText.escape(it)}") }
            text.description?.let { add("DESCRIPTION:${IcsText.escape(it)}") }
            add("CLASS:PRIVATE")
            add("TRANSP:OPAQUE")
            add("STATUS:CONFIRMED")
            add("END:VEVENT")
            add("END:VCALENDAR")
        }
        return lines.joinToString("") { IcsText.fold(it) }.toByteArray(Charsets.UTF_8)
    }

    private fun times(time: AppointmentTime): List<String> = when (time) {
        is AppointmentTime.AllDay -> listOf(
            "DTSTART;VALUE=DATE:${DATE.format(time.date)}",
            "DTEND;VALUE=DATE:${DATE.format(time.date.plusDays(1))}",
        )
        is AppointmentTime.Timed -> {
            val resolved = AppointmentTimes.resolve(time)
            listOf("DTSTART:${stamp(resolved.startUtcMs)}", "DTEND:${stamp(resolved.endUtcMs)}")
        }
    }

    private fun stamp(epochMs: Long): String = STAMP.format(Instant.ofEpochMilli(epochMs))

    private companion object {
        const val PRODID = "-//ics-export//1.0//EN"
        val STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC)
        val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("uuuuMMdd")
    }
}
