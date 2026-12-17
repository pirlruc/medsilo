package com.pirlruc.medsilo.domain.appointment

import java.time.LocalDate
import java.time.ZoneId

/** Whether an appointment still stands. [code] is the stable stored value; never rename one. */
enum class AppointmentStatus(val code: String) {
    PLANNED("PLANNED"),
    CANCELLED("CANCELLED"),
    ;

    companion object {
        /** The status stored as [code], or null for a code this build does not know. */
        fun fromCode(code: String): AppointmentStatus? = entries.firstOrNull { it.code == code }
    }
}

/**
 * The event reminder an appointment asks for. It applies in direct calendar mode only, never to MedSilo's own
 * notifications. [minutes] is the stored value; null means none.
 */
enum class ReminderChoice(val minutes: Int?) {
    NONE(null),
    ONE_HOUR(60),
    ONE_DAY(1440),
    ;

    companion object {
        /** The choice stored as [minutes], or null for a value this build does not offer. */
        fun fromMinutes(minutes: Int?): ReminderChoice? = entries.firstOrNull { it.minutes == minutes }
    }
}

/**
 * When an appointment happens, as the wall clock of [zone]. The instant is worked out at read time by
 * [AppointmentTimes], so a change in the zone's rules never rewrites what the person typed.
 */
sealed interface AppointmentTime {
    val date: LocalDate
    val zone: ZoneId

    /** From [minuteOfDay] (0..1439) for [durationMinutes] (5..1440). */
    data class Timed(override val date: LocalDate, val minuteOfDay: Int, val durationMinutes: Int, override val zone: ZoneId) :
        AppointmentTime

    /** One whole calendar day; it has no clock time. */
    data class AllDay(override val date: LocalDate, override val zone: ZoneId) : AppointmentTime
}

/**
 * Which of the appointment's own fields may leave MedSilo in a calendar event or file. Everything is off by default;
 * [ownTitle] is text the person typed for the event title and is never taken from a name.
 */
data class EventShare(
    val reason: Boolean = false,
    val provider: Boolean = false,
    val place: Boolean = false,
    val notes: Boolean = false,
    val ownTitle: String? = null,
) {
    /** The stored bit mask: 1 reason, 2 provider, 4 place, 8 notes. */
    val mask: Int
        get() = (if (reason) REASON else 0) or (if (provider) PROVIDER else 0) or (if (place) PLACE else 0) or (if (notes) NOTES else 0)

    companion object {
        const val REASON: Int = 1
        const val PROVIDER: Int = 2
        const val PLACE: Int = 4
        const val NOTES: Int = 8
        const val ALL: Int = REASON or PROVIDER or PLACE or NOTES

        /** The share of a stored [mask] and [ownTitle], or null when [mask] has a bit this build does not know. */
        fun fromMask(mask: Int, ownTitle: String?): EventShare? = if (mask and ALL.inv() != 0) {
            null
        } else {
            EventShare(mask and REASON != 0, mask and PROVIDER != 0, mask and PLACE != 0, mask and NOTES != 0, ownTitle)
        }
    }
}

/** One appointment of the person whose database this is. It never holds a person name. */
data class Appointment(
    val id: String,
    /** Random UUID that never changes. It is the `.ics` UID only and is never written to a calendar. */
    val icsUid: String,
    val time: AppointmentTime,
    val reason: String?,
    val provider: String?,
    val place: String?,
    val prepNotes: String?,
    val status: AppointmentStatus,
    val share: EventShare,
    val reminder: ReminderChoice,
    /** Goes up by one on every save; it is the `.ics` SEQUENCE and the writer's "is the event current?". */
    val revision: Int,
    val createdAt: Long,
    val updatedAt: Long,
)
