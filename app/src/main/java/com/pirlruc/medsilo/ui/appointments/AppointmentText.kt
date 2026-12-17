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

/**
 * What an appointment screen can do to the host's back stack. [replace] swaps the top entry (a new appointment, once saved).
 * [externalUi] is told while the calendar app, the share sheet or a permission dialog covers the app.
 */
internal class AppointmentNav(
    val push: (RecordsRoute) -> Unit,
    val replace: (RecordsRoute) -> Unit,
    val back: () -> Unit,
    val externalUi: (Boolean) -> Unit = {},
)

/** Where the list leads; navigation stays with the host. */
class AppointmentListNavigation(val add: () -> Unit, val open: (String) -> Unit, val back: () -> Unit, val settings: () -> Unit = {})

/** Where the detail leads; ids only. */
class AppointmentDetailNavigation(
    val edit: () -> Unit,
    val recordVisit: () -> Unit,
    val openRecord: (String) -> Unit,
    val back: () -> Unit,
    val calendarSettings: () -> Unit = {},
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

    const val CALENDAR_SETTINGS_OPEN = "appt_calendar_settings_open"
    const val CAL_STATE = "cal_state"
    const val CAL_NOTICE_CHANGED = "cal_notice_changed"
    const val CAL_NOTICE_ZONE = "cal_notice_zone"
    const val CAL_NOTICE_COPY = "cal_notice_copy"
    const val CAL_NOT_UPDATED = "cal_not_updated"
    const val CAL_ADD = "cal_add"
    const val CAL_OPEN_APP = "cal_open_app"
    const val CAL_UPDATE = "cal_update"
    const val CAL_CHECK_TEXT = "cal_check_text"
    const val CAL_REMOVE = "cal_remove"
    const val CAL_SHARE = "cal_share"
    const val CAL_OPEN_EVENT = "cal_open_event"
    const val CAL_TRY_AGAIN = "cal_try_again"
    const val CAL_DELETE_IN_APP = "cal_delete_in_app"
    const val CAL_SETTINGS = "cal_settings"
    const val CAL_WORKING = "cal_working"
    const val CAL_NOTE = "cal_note"
    const val CAL_NOTE_DISMISS = "cal_note_dismiss"
    const val CAL_CANCEL_REMOVE = "cal_cancel_remove"
    const val CAL_WARNING = "cal_warning"
    const val CAL_WARNING_PREVIEW = "cal_warning_preview"
    const val CAL_WARNING_DESTINATION = "cal_warning_destination"
    const val CAL_WARNING_CONTINUE = "cal_warning_continue"
    const val CAL_WARNING_CANCEL = "cal_warning_cancel"
    const val CAL_WARNING_GONE_COPY = "cal_warning_gone_copy"
    const val SHARE_OWN_TITLE = "appt_edit_own_title"
    const val SHARE_PREVIEW = "appt_edit_share_preview"

    const val SETTINGS = "cal_settings_screen"
    const val SETTINGS_SWITCH = "cal_settings_switch"
    const val SETTINGS_ASKING = "cal_settings_asking"
    const val SETTINGS_BLOCKED = "cal_settings_blocked"
    const val SETTINGS_OPEN = "cal_settings_open"
    const val SETTINGS_ACCESS_OFF = "cal_settings_access_off"
    const val SETTINGS_ALLOW = "cal_settings_allow"
    const val SETTINGS_NO_STORAGE = "cal_settings_no_storage"
    const val SETTINGS_NONE = "cal_settings_none"
    const val SETTINGS_SHARED_HINT = "cal_settings_shared_hint"
    const val SETTINGS_MISSING = "cal_settings_missing"
    const val SETTINGS_REMOVE_ALL = "cal_settings_remove_all"
    const val SETTINGS_REMOVING = "cal_settings_removing"
    const val SETTINGS_REPORT = "cal_settings_report"
    const val SETTINGS_FAILED = "cal_settings_failed"
    const val RECORD_FROM = "record_from_appointment"

    const val LEFTOVERS = "cal_leftovers"
    const val LEFTOVER_NOTE = "cal_leftover_note"
    const val LEFTOVER_NOTE_DISMISS = "cal_leftover_note_dismiss"

    fun row(appointmentId: String): String = "appt_row_$appointmentId"

    /** A calendar in the picker, by its provider id; never its name or account. */
    fun calendar(calendarId: Long): String = "cal_pick_$calendarId"

    fun share(field: ShareField): String = "appt_share_${field.name.lowercase()}"

    /** One badge of one list row: the appointment id and the badge name only. */
    internal fun badge(appointmentId: String, badge: ListBadge): String = "appt_badge_${badge.name.lowercase()}_$appointmentId"

    fun reminder(choice: ReminderChoice): String = "appt_reminder_${choice.name.lowercase()}"

    /** One leftover row of the list banner, by its index in the banner: a leftover carries no appointment id. */
    fun leftover(index: Int): String = "cal_leftover_$index"

    /** "Open in calendar" of leftover [index]. */
    fun leftoverOpen(index: Int): String = "cal_leftover_open_$index"

    /** "Try again" of leftover [index]. */
    fun leftoverTryAgain(index: Int): String = "cal_leftover_try_again_$index"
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
