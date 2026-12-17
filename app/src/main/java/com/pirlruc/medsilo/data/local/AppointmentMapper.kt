package com.pirlruc.medsilo.data.local

import com.pirlruc.medsilo.domain.appointment.Appointment
import com.pirlruc.medsilo.domain.appointment.AppointmentStatus
import com.pirlruc.medsilo.domain.appointment.AppointmentTime
import com.pirlruc.medsilo.domain.appointment.AppointmentTimes
import com.pirlruc.medsilo.domain.appointment.AppointmentValidator
import com.pirlruc.medsilo.domain.appointment.EventShare
import com.pirlruc.medsilo.domain.appointment.ReminderChoice
import java.time.LocalDate

/** Rows to domain and back. A row this build cannot read gives null and is left out of lists, never thrown at the screen. */
internal object AppointmentMapper {
    fun toEntity(appointment: Appointment): AppointmentEntity {
        val resolved = AppointmentTimes.resolve(appointment.time)
        val timed = appointment.time as? AppointmentTime.Timed
        return AppointmentEntity(
            id = appointment.id,
            icsUid = appointment.icsUid,
            startEpochDay = appointment.time.date.toEpochDay(),
            startMinute = timed?.minuteOfDay,
            durationMinutes = timed?.durationMinutes,
            zoneId = appointment.time.zone.id,
            startsAtMs = resolved.startUtcMs,
            endsAtMs = resolved.endUtcMs,
            reason = appointment.reason,
            provider = appointment.provider,
            place = appointment.place,
            prepNotes = appointment.prepNotes,
            status = appointment.status.code,
            shareMask = appointment.share.mask,
            ownTitle = appointment.share.ownTitle,
            reminderMinutes = appointment.reminder.minutes,
            revision = appointment.revision,
            createdAt = appointment.createdAt,
            updatedAt = appointment.updatedAt,
        )
    }

    fun toDomain(row: AppointmentEntity): Appointment? {
        val time = timeOf(row)
        val status = AppointmentStatus.fromCode(row.status)
        val share = EventShare.fromMask(row.shareMask, row.ownTitle)
        val reminder = ReminderChoice.fromMinutes(row.reminderMinutes)
        if (time == null || status == null || share == null || reminder == null) return null
        return Appointment(
            id = row.id,
            icsUid = row.icsUid,
            time = time,
            reason = row.reason,
            provider = row.provider,
            place = row.place,
            prepNotes = row.prepNotes,
            status = status,
            share = share,
            reminder = reminder,
            revision = row.revision,
            createdAt = row.createdAt,
            updatedAt = row.updatedAt,
        )
    }

    private fun timeOf(row: AppointmentEntity): AppointmentTime? {
        val zone = AppointmentValidator.parseZone(row.zoneId) ?: return null
        val date = runCatching { LocalDate.ofEpochDay(row.startEpochDay) }.getOrNull() ?: return null
        val minute = row.startMinute
        val duration = row.durationMinutes
        return when {
            minute == null && duration == null -> AppointmentTime.AllDay(date, zone)
            minute != null && duration != null -> AppointmentTime.Timed(date, minute, duration, zone)
            else -> null
        }
    }
}
