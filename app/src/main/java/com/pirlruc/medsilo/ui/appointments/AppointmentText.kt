package com.pirlruc.medsilo.ui.appointments

import androidx.annotation.StringRes
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.domain.appointment.AppointmentIssue
import com.pirlruc.medsilo.domain.appointment.AppointmentTime
import com.pirlruc.medsilo.domain.appointment.AppointmentTimes
import com.pirlruc.medsilo.domain.appointment.ReminderChoice
import com.pirlruc.medsilo.ui.medication.MedicationText
import com.pirlruc.medsilo.ui.records.RecordsRoute
import java.time.Instant
import java.time.LocalDate
import java.time.chrono.IsoChronology
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.format.FormatStyle
import java.util.Locale

/** What an appointment screen can do to the host's back stack. [replace] swaps the top entry (a new appointment, once saved). */
internal class AppointmentNav(val push: (RecordsRoute) -> Unit, val replace: (RecordsRoute) -> Unit, val back: () -> Unit)

/** Where the list leads; navigation stays with the host. */
class AppointmentListNavigation(val add: () -> Unit, val open: (String) -> Unit, val back: () -> Unit)

/** Where the detail leads; ids only. */
class AppointmentDetailNavigation(
    val edit: () -> Unit,
    val recordVisit: () -> Unit,
    val openRecord: (String) -> Unit,
    val back: () -> Unit,
)

/**
 * Stable `testTag` ids of the appointment screens (CUI-A11Y-001). They carry appointment UUIDs and enum names, never a
 * reason, provider, place or note.
 */
object AppointmentTags {
    const val LIST = "appt_list"
    const val SEARCH = "appt_search"
    const val CLEAR_SEARCH = "appt_clear_search"
    const val ADD = "appt_add"
    const val EMPTY = "appt_empty"
    const val EMPTY_UPCOMING = "appt_empty_upcoming"
    const val EMPTY_PAST = "appt_empty_past"
    const val NO_MATCHES = "appt_no_matches"
    const val UPCOMING = "appt_upcoming"
    const val PAST = "appt_past"
    const val CLOSED = "appt_closed"
    const val MISSING = "appt_missing"
    const val MESSAGE = "appt_message"
    const val MESSAGE_DISMISS = "appt_message_dismiss"

    const val DETAIL = "appt_detail"
    const val EDIT_OPEN = "appt_edit_open"
    const val CANCELLED = "appt_cancelled"
    const val ZONE_LABEL = "appt_zone_label"
    const val RECORD_VISIT = "appt_record_visit"
    const val OPEN_RECORD = "appt_open_record"
    const val CALENDAR = "appt_calendar"
    const val CANCEL = "appt_cancel"
    const val DELETE = "appt_delete"
    const val CONFIRM = "appt_confirm"
    const val CONFIRM_YES = "appt_confirm_yes"
    const val CONFIRM_NO = "appt_confirm_no"
    const val BUSY = "appt_busy"

    const val FORM = "appt_form"
    const val DATE = "appt_edit_date"
    const val ALL_DAY = "appt_edit_all_day"
    const val TIME = "appt_edit_time"
    const val DURATION = "appt_edit_duration"
    const val ZONE = "appt_edit_zone"
    const val USE_DEVICE_ZONE = "appt_edit_use_device_zone"
    const val TIME_NOTE = "appt_edit_time_note"
    const val REASON = "appt_edit_reason"
    const val PROVIDER = "appt_edit_provider"
    const val PLACE = "appt_edit_place"
    const val NOTES = "appt_edit_notes"
    const val REMINDER = "appt_edit_reminder"
    const val ISSUES = "appt_edit_issues"
    const val SAVE = "appt_edit_save"
    const val SAVING = "appt_edit_saving"
    const val RELOAD = "appt_edit_reload"
    const val TIME_DIALOG = "appt_time_dialog"
    const val TIME_OK = "appt_time_ok"
    const val TIME_CANCEL = "appt_time_cancel"

    fun row(appointmentId: String): String = "appt_row_$appointmentId"

    fun reminder(choice: ReminderChoice): String = "appt_reminder_${choice.name.lowercase()}"
}

/** A note on the typed time: it does not exist ([Gap], saved as [Gap.savedMinute]) or happens twice ([Overlap]). */
sealed interface TimeNote {
    data class Gap(val savedMinute: Int) : TimeNote

    data object Overlap : TimeNote
}

/** Formatting and string choices of the appointment screens. Pure, so every branch is unit-tested. */
object AppointmentText {
    private const val MINUTES_PER_HOUR = 60

    /** [date] as the locale's medium date after the short weekday, e.g. "Wed, 16 Dec 2026". */
    fun weekdayDate(date: LocalDate, locale: Locale): String {
        val pattern = DateTimeFormatterBuilder.getLocalizedDateTimePattern(FormatStyle.MEDIUM, null, IsoChronology.INSTANCE, locale)
        return DateTimeFormatter.ofPattern("EEE, $pattern", locale).format(date)
    }

    /** [minute] of the day as the locale's short time. */
    fun clock(minute: Int, locale: Locale): String = MedicationText.clock(minute, locale)

    /** When a timed appointment ends, in its own zone; with the date when it ends on another day. */
    fun end(time: AppointmentTime.Timed, locale: Locale): String {
        val end = Instant.ofEpochMilli(AppointmentTimes.resolve(time).endUtcMs).atZone(time.zone).toLocalDateTime()
        val clock = clock(end.hour * MINUTES_PER_HOUR + end.minute, locale)
        return if (end.toLocalDate() == time.date) clock else "${weekdayDate(end.toLocalDate(), locale)} $clock"
    }

    /** A zone id as people read it: `America/Sao_Paulo` becomes "America/Sao Paulo". */
    fun zoneName(zoneId: String): String = zoneId.replace('_', ' ')

    /** The note for a timed [time] whose wall clock is skipped or repeated in its zone; null otherwise. */
    fun timeNote(time: AppointmentTime): TimeNote? {
        if (time !is AppointmentTime.Timed) return null
        val resolved = AppointmentTimes.resolve(time)
        val wall = resolved.wall as AppointmentTime.Timed
        return when {
            resolved.gapShifted -> TimeNote.Gap(wall.minuteOfDay)
            resolved.ambiguous -> TimeNote.Overlap
            else -> null
        }
    }

    @StringRes
    fun reminder(choice: ReminderChoice): Int = when (choice) {
        ReminderChoice.NONE -> R.string.appt_reminder_none
        ReminderChoice.ONE_HOUR -> R.string.appt_reminder_hour
        ReminderChoice.ONE_DAY -> R.string.appt_reminder_day
    }

    @StringRes
    fun message(message: AppointmentMessage): Int = when (message) {
        AppointmentMessage.CHANGED -> R.string.appt_msg_changed
        AppointmentMessage.NOT_FOUND -> R.string.appt_msg_not_found
        AppointmentMessage.LOCKED -> R.string.appt_msg_locked
        AppointmentMessage.FAILED -> R.string.appt_msg_failed
        AppointmentMessage.CANCEL_CHANGED -> R.string.appt_msg_cancel_changed
        AppointmentMessage.NOT_DONE -> R.string.appt_msg_not_done
    }

    /** The distinct messages for [issues], in a stable order. */
    fun issues(issues: Set<AppointmentIssue>): List<Int> = AppointmentIssue.entries.filter { it in issues }.map(::issue)

    @StringRes
    private fun issue(issue: AppointmentIssue): Int = when (issue) {
        AppointmentIssue.REASON_INVALID -> R.string.appt_issue_reason
        AppointmentIssue.PROVIDER_INVALID -> R.string.appt_issue_provider
        AppointmentIssue.PLACE_INVALID -> R.string.appt_issue_place
        AppointmentIssue.NOTES_INVALID -> R.string.appt_issue_notes
        AppointmentIssue.OWN_TITLE_INVALID -> R.string.appt_issue_own_title
        AppointmentIssue.DATE_OUT_OF_RANGE -> R.string.appt_issue_date
        AppointmentIssue.MINUTE_OUT_OF_RANGE -> R.string.appt_issue_minute
        AppointmentIssue.DURATION_OUT_OF_RANGE -> R.string.appt_issue_duration
        AppointmentIssue.ZONE_INVALID -> R.string.appt_issue_zone
    }
}

/** A fixed message after a write did not go through. */
enum class AppointmentMessage { CHANGED, NOT_FOUND, LOCKED, FAILED, CANCEL_CHANGED, NOT_DONE }
