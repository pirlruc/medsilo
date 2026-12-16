package com.pirlruc.medsilo.calendar

import com.pirlruc.medsilo.data.local.AppointmentEventEntity
import com.pirlruc.medsilo.data.local.CalendarLinkMapper
import com.pirlruc.medsilo.data.local.CalendarSettingEntity
import com.pirlruc.medsilo.domain.appointment.Appointment
import com.pirlruc.medsilo.domain.appointment.AppointmentTime
import com.pirlruc.medsilo.domain.appointment.AppointmentTimes
import com.pirlruc.medsilo.domain.appointment.CalendarFingerprint
import com.pirlruc.medsilo.domain.appointment.EventHash
import com.pirlruc.medsilo.domain.appointment.EventLabels
import com.pirlruc.medsilo.domain.appointment.EventRow
import com.pirlruc.medsilo.domain.appointment.EventText
import com.pirlruc.medsilo.domain.appointment.LinkState
import com.pirlruc.medsilo.domain.appointment.WrittenValues

/** Pure builders for what the writer sends to the provider and stores in `appointment_event`. */
internal object CalendarRows {
    /** The time zone an all-day event carries in the provider. */
    private const val ALL_DAY_ZONE = "UTC"

    /** What [appointment] writes to the calendar: only its own shared text, and its reminder (direct mode only). */
    fun fieldsOf(appointment: Appointment, labels: EventLabels): EventFields {
        val text = EventText.of(appointment, labels)
        val resolved = AppointmentTimes.resolve(appointment.time)
        val allDay = appointment.time is AppointmentTime.AllDay
        return EventFields(
            title = text.title,
            location = text.location,
            description = text.description,
            startMs = resolved.startUtcMs,
            endMs = resolved.endUtcMs,
            allDay = allDay,
            timezone = if (allDay) ALL_DAY_ZONE else appointment.time.zone.id,
            reminderMinutes = appointment.reminder.minutes,
        )
    }

    /** The values [fields] will have in [calendarId]: the intended `written_*` at `PENDING_INSERT`. */
    fun intended(calendarId: Long, fields: EventFields): WrittenValues = WrittenValues(
        calendarId,
        fields.startMs,
        fields.endMs,
        fields.allDay,
        fields.timezone,
        EventHash.of(fields.title, fields.location, fields.description),
    )

    /** [row] with `written_*` set to [intended] at [revision]: what a pending insert is about to write. */
    fun withIntended(row: AppointmentEventEntity, intended: WrittenValues, revision: Int): AppointmentEventEntity = row.copy(
        writtenRevision = revision,
        writtenStartMs = intended.startMs,
        writtenEndMs = intended.endMs,
        writtenAllDay = intended.allDay,
        writtenTimezone = intended.timezone,
        writtenTextHash = intended.textHash,
    )

    /** The fingerprint of the calendar [setting] chose, or null while none is chosen. */
    fun fingerprintOf(setting: CalendarSettingEntity?): String? = setting?.takeIf { it.calendarId != null }?.let {
        CalendarFingerprint.of(it.accountType, it.accountName, it.ownerAccount, it.calendarName)
    }

    /** A new `PENDING_INSERT` row with the intended values, [uid] as the new hidden id and [prior]'s ids retired. */
    fun pending(
        appointment: Appointment,
        setting: CalendarSettingEntity,
        fields: EventFields,
        uid: String,
        consent: String,
        prior: AppointmentEventEntity?,
        now: Long,
    ): AppointmentEventEntity {
        val calendar = checkNotNull(setting.calendarId)
        val base = fresh(appointment, setting, intended(calendar, fields), uid, consent, now)
        val earlier = prior?.let(CalendarLinkMapper::toDomain)
        val retired = earlier?.let { it.retiredUids + listOfNotNull(it.eventUid) }.orEmpty()
        return base.copy(retiredEventUids = CalendarLinkMapper.retired(retired))
    }

    private fun fresh(
        appointment: Appointment,
        setting: CalendarSettingEntity,
        intended: WrittenValues,
        uid: String,
        consent: String,
        now: Long,
    ) = AppointmentEventEntity(
        appointmentId = appointment.id,
        state = LinkState.PENDING_INSERT.code,
        eventUid = uid,
        retiredEventUids = null,
        calendarId = intended.calendarId,
        calendarFingerprint = fingerprintOf(setting),
        eventId = null,
        syncId = null,
        writtenRevision = appointment.revision,
        writtenStartMs = intended.startMs,
        writtenEndMs = intended.endMs,
        writtenAllDay = intended.allDay,
        writtenTimezone = intended.timezone,
        writtenTextHash = intended.textHash,
        consentedTextHash = consent,
        notices = 0,
        changedAt = now,
    )

    /** A `HANDED_OFF` row: the calendar app was opened with the text whose hash is [consent]. Earlier hidden ids are kept as retired. */
    fun handedOff(appointment: Appointment, consent: String, prior: AppointmentEventEntity?, now: Long): AppointmentEventEntity {
        val earlier = prior?.let(CalendarLinkMapper::toDomain)
        val retired = earlier?.let { it.retiredUids + listOfNotNull(it.eventUid) }.orEmpty()
        return AppointmentEventEntity(
            appointmentId = appointment.id,
            state = LinkState.HANDED_OFF.code,
            eventUid = null,
            retiredEventUids = CalendarLinkMapper.retired(retired),
            calendarId = null,
            calendarFingerprint = null,
            eventId = null,
            syncId = null,
            writtenRevision = appointment.revision,
            writtenStartMs = null,
            writtenEndMs = null,
            writtenAllDay = null,
            writtenTimezone = null,
            writtenTextHash = null,
            consentedTextHash = consent,
            notices = 0,
            changedAt = now,
        )
    }

    /** [row] after a read-back: `LINKED`, with the event's provider id and the values the provider reports. */
    fun linked(row: AppointmentEventEntity, back: EventRow, revision: Int, now: Long): AppointmentEventEntity = written(
        row.copy(state = LinkState.LINKED.code, eventId = back.meta.eventId, eventUid = back.meta.eventUid ?: row.eventUid),
        back,
        revision,
        now,
    )

    /** [row] with `written_*`, the sync id and the calendar taken from the read-back [back], at [revision]. */
    fun written(row: AppointmentEventEntity, back: EventRow, revision: Int, now: Long): AppointmentEventEntity = row.copy(
        eventId = back.meta.eventId,
        syncId = back.meta.syncId ?: row.syncId,
        writtenRevision = revision,
        writtenStartMs = back.meta.startMs,
        writtenEndMs = back.meta.endMs,
        writtenAllDay = back.meta.allDay,
        writtenTimezone = back.meta.timezone,
        writtenTextHash = back.textHash,
        changedAt = now,
    )
}
