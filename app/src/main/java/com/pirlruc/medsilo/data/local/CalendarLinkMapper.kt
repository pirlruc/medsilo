package com.pirlruc.medsilo.data.local

import com.pirlruc.medsilo.domain.appointment.CalendarLink
import com.pirlruc.medsilo.domain.appointment.LinkState
import com.pirlruc.medsilo.domain.appointment.WrittenValues

/** `appointment_event` rows to the domain link and back. A row with a state this build does not know gives null. */
internal object CalendarLinkMapper {
    /** At most this many retired ids are kept; an older copy of the event is then left alone as an extra copy, which is safe. */
    const val MAX_RETIRED: Int = 8
    private const val SEPARATOR = ","

    fun toDomain(row: AppointmentEventEntity): CalendarLink? {
        val state = LinkState.fromCode(row.state) ?: return null
        return CalendarLink(
            appointmentId = row.appointmentId,
            state = state,
            eventUid = row.eventUid,
            retiredUids = row.retiredEventUids.orEmpty().split(SEPARATOR).filter { it.isNotEmpty() },
            calendarId = row.calendarId,
            fingerprint = row.calendarFingerprint,
            eventId = row.eventId,
            syncId = row.syncId,
            writtenRevision = row.writtenRevision,
            written = writtenOf(row),
            consentedTextHash = row.consentedTextHash,
            notices = row.notices,
            changedAt = row.changedAt,
            deleteTries = row.deleteTries,
        )
    }

    /** A leftover as a link with no appointment: [CalendarLink.appointmentId] is empty, and its identity is [CalendarLink.eventUid]. */
    fun toDomain(row: CalendarLeftoverEntity): CalendarLink? {
        val state = LinkState.fromCode(row.state) ?: return null
        val calendar = row.calendarId
        val start = row.writtenStartMs
        val end = row.writtenEndMs
        val allDay = row.writtenAllDay
        val zone = row.writtenTimezone
        val text = row.writtenTextHash
        val written = if (calendar == null || start == null || end == null || allDay == null || zone == null || text == null) {
            null
        } else {
            WrittenValues(calendar, start, end, allDay, zone, text)
        }
        return CalendarLink(
            appointmentId = "",
            state = state,
            eventUid = row.eventUid,
            retiredUids = row.retiredEventUids.orEmpty().split(SEPARATOR).filter { it.isNotEmpty() },
            calendarId = calendar,
            fingerprint = row.calendarFingerprint,
            eventId = row.eventId,
            syncId = row.syncId,
            writtenRevision = null,
            written = written,
            consentedTextHash = null,
            notices = 0,
            changedAt = row.changedAt,
            deleteTries = row.deleteTries,
        )
    }

    /** The leftover that keeps [link]'s event identity in [state] after its appointment is deleted; null without a hidden id. */
    fun leftoverOf(link: CalendarLink, state: LinkState, now: Long): CalendarLeftoverEntity? {
        val uid = link.eventUid ?: return null
        val written = link.written
        return CalendarLeftoverEntity(
            eventUid = uid,
            retiredEventUids = retired(link.retiredUids),
            eventId = link.eventId,
            syncId = link.syncId,
            calendarId = link.calendarId,
            calendarFingerprint = link.fingerprint,
            writtenStartMs = written?.startMs,
            writtenEndMs = written?.endMs,
            writtenAllDay = written?.allDay,
            writtenTimezone = written?.timezone,
            writtenTextHash = written?.textHash,
            deleteTries = link.deleteTries,
            state = state.code,
            changedAt = now,
        )
    }

    private fun writtenOf(row: AppointmentEventEntity): WrittenValues? {
        val calendar = row.calendarId
        val start = row.writtenStartMs
        val end = row.writtenEndMs
        val allDay = row.writtenAllDay
        val zone = row.writtenTimezone
        val text = row.writtenTextHash
        return if (calendar == null || start == null || end == null || allDay == null || zone == null || text == null) {
            null
        } else {
            WrittenValues(calendar, start, end, allDay, zone, text)
        }
    }

    /** [uids] as stored: the newest [MAX_RETIRED], comma-separated, or null when there are none. */
    fun retired(uids: List<String>): String? = uids.takeLast(MAX_RETIRED).joinToString(SEPARATOR).ifEmpty { null }
}
