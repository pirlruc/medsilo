package com.pirlruc.medsilo.domain.appointment

import java.time.LocalDate
import java.time.ZoneId

/** Synthetic appointments only. */
internal object AppointmentFixtures {
    val lisbon: ZoneId = ZoneId.of("Europe/Lisbon")

    fun timed(date: LocalDate = LocalDate.of(2026, 5, 4), minute: Int = 600, duration: Int = 30, zone: ZoneId = lisbon) = AppointmentTime.Timed(date, minute, duration, zone)

    fun appointment(
        id: String = "a1",
        time: AppointmentTime = timed(),
        status: AppointmentStatus = AppointmentStatus.PLANNED,
    ) = Appointment(
        id = id,
        icsUid = "uid-$id",
        time = time,
        reason = "Synthetic check-up",
        provider = "Clinic A",
        place = null,
        prepNotes = null,
        status = status,
        share = EventShare(),
        reminder = ReminderChoice.NONE,
        revision = 1,
        createdAt = 1,
        updatedAt = 1,
    )
}
