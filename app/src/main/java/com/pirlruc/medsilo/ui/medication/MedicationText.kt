package com.pirlruc.medsilo.ui.medication

import androidx.annotation.StringRes
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.domain.medication.DoseOutcome
import com.pirlruc.medsilo.domain.medication.DoseSlot
import com.pirlruc.medsilo.domain.medication.MedicationIssue
import com.pirlruc.medsilo.domain.medication.StockEventKind
import com.pirlruc.medsilo.ui.records.RecordsRoute
import com.pirlruc.medsilo.ui.reminders.ReminderAccessPort
import java.math.BigDecimal
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale

/** What a medication screen can do to the host's back stack. [replace] swaps the top entry (a new medicine, once saved). */
internal class MedicationNav(val push: (RecordsRoute) -> Unit, val replace: (RecordsRoute) -> Unit, val back: () -> Unit)

/** The app-wide reminder access the medication screens show, and the external-UI hook for the system screens. */
internal class MedicationReminders(val access: ReminderAccessPort, val externalUi: (Boolean) -> Unit)

/** Where the medicine list leads; navigation stays with the host. */
class MedicationListNavigation(
    val add: () -> Unit,
    val open: (String) -> Unit,
    val today: () -> Unit,
    val back: () -> Unit,
    val reminders: () -> Unit,
)

/** Where the medicine form leads. Ids only, never a label. */
class MedicationEditNavigation(
    val schedule: (scheduleId: String?) -> Unit,
    val stock: () -> Unit,
    val history: () -> Unit,
    val back: () -> Unit,
    val logDose: () -> Unit,
)

/**
 * Stable `testTag` ids of the medication screens (CUI-A11Y-001). They carry medicine, schedule, log and stock UUIDs,
 * enum names and minutes of the day, never a medicine name.
 */
object MedicationTags {
    const val LIST = "med_list"
    const val ADD = "med_add"
    const val TODAY_OPEN = "med_today_open"
    const val EMPTY = "med_empty"
    const val CLOSED = "med_closed"
    const val MISSING = "med_missing"
    const val DISCLAIMER = "med_disclaimer"
    const val MESSAGE = "med_message"
    const val MESSAGE_DISMISS = "med_message_dismiss"
    const val ISSUES = "med_issues"
    const val SAVING = "med_saving"

    const val EDIT = "med_edit"
    const val LABEL = "med_edit_label"
    const val UNIT = "med_edit_unit"
    const val AS_NEEDED = "med_edit_as_needed"
    const val LEAD = "med_edit_lead"
    const val ARCHIVED = "med_edit_archived"
    const val REMINDERS = "med_edit_reminders"
    const val SAVE = "med_edit_save"
    const val SCHEDULE_ADD = "med_schedule_add"
    const val STOCK_OPEN = "med_stock_open"
    const val HISTORY_OPEN = "med_history_open"
    const val DELETE = "med_delete"

    const val SCHEDULE = "schedule_edit"
    const val EVERY_N = "schedule_every_n"
    const val TIME_ADD = "schedule_time_add"
    const val START = "schedule_start"
    const val END = "schedule_end"
    const val DOSE = "schedule_dose"
    const val SCHEDULE_SAVE = "schedule_save"
    const val SCHEDULE_REMOVE = "schedule_remove"
    const val TIME_DIALOG = "schedule_time_dialog"
    const val TIME_OK = "schedule_time_ok"
    const val TIME_CANCEL = "schedule_time_cancel"

    const val TODAY = "today_list"
    const val TODAY_EMPTY = "today_empty"

    const val HISTORY = "history_list"
    const val HISTORY_EMPTY = "history_empty"

    const val PRN_LOG = "prn_log"
    const val PRN_DAY_TODAY = "prn_day_today"
    const val PRN_DAY_YESTERDAY = "prn_day_yesterday"
    const val PRN_TIME = "prn_time"
    const val PRN_AMOUNT = "prn_amount"
    const val PRN_SAVE = "prn_save"
    const val PRN_ISSUES = "prn_issues"
    const val PRN_LOG_OPEN = "med_prn_log_open"

    const val STOCK = "stock_screen"
    const val AMOUNT = "stock_amount"
    const val STOCK_SAVE = "stock_save"
    const val ESTIMATE = "stock_estimate"
    const val REFILL_DATE = "stock_refill_date"
    const val LAST_COUNT = "stock_last_count"

    fun row(medicationId: String): String = "med_row_$medicationId"

    fun schedule(scheduleId: String): String = "med_schedule_$scheduleId"

    fun pattern(kind: PatternKind): String = "schedule_pattern_${kind.name.lowercase()}"

    fun weekday(day: DayOfWeek): String = "schedule_day_${day.name.lowercase()}"

    fun time(minute: Int): String = "schedule_time_$minute"

    fun slot(slot: DoseSlot): String = "today_slot_${slot.scheduleId}_${slot.minute}"

    fun taken(slot: DoseSlot): String = "today_taken_${slot.scheduleId}_${slot.minute}"

    fun skipDose(slot: DoseSlot): String = "today_skip_${slot.scheduleId}_${slot.minute}"

    fun status(slot: DoseSlot): String = "today_status_${slot.scheduleId}_${slot.minute}"

    fun historyRow(logId: String): String = "history_row_$logId"

    fun prnCard(medicationId: String): String = "today_prn_$medicationId"

    fun prnLogDose(medicationId: String): String = "today_prn_log_$medicationId"

    fun prnNone(medicationId: String): String = "today_prn_none_$medicationId"

    fun prnTime(doseId: String): String = "today_prn_time_$doseId"

    fun historyRemove(doseId: String): String = "history_remove_$doseId"

    fun stockKind(kind: StockEventKind): String = "stock_kind_${kind.name.lowercase()}"

    fun stockRow(eventId: String): String = "stock_row_$eventId"
}

/** Formatting and string choices of the medication screens. Pure, so every branch is unit-tested. */
object MedicationText {
    private const val SECONDS_PER_MINUTE = 60L

    /** [minute] of the day as the locale's short time. */
    fun clock(minute: Int, locale: Locale): String =
        DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale).format(LocalTime.ofSecondOfDay(minute * SECONDS_PER_MINUTE))

    /** Stock units as plain text without trailing zeros ("1.5", "30"). */
    fun units(value: BigDecimal): String = value.stripTrailingZeros().toPlainString()

    /** The short name of [day] in [locale]. */
    fun weekday(day: DayOfWeek, locale: Locale): String = day.getDisplayName(TextStyle.SHORT, locale)

    /** The neutral status word of a slot: Taken, Skipped or Not logged. */
    @StringRes
    fun status(outcome: DoseOutcome?): Int = when (outcome) {
        DoseOutcome.TAKEN -> R.string.med_status_taken
        DoseOutcome.SKIPPED -> R.string.med_status_skipped
        null -> R.string.med_status_not_logged
    }

    @StringRes
    fun stockKind(kind: StockEventKind): Int = when (kind) {
        StockEventKind.BASELINE -> R.string.med_stock_kind_baseline
        StockEventKind.REFILL -> R.string.med_stock_kind_refill
        StockEventKind.ADJUSTMENT -> R.string.med_stock_kind_adjustment
    }

    @StringRes
    fun stockHint(kind: StockEventKind): Int = when (kind) {
        StockEventKind.BASELINE -> R.string.med_stock_hint_baseline
        StockEventKind.REFILL -> R.string.med_stock_hint_refill
        StockEventKind.ADJUSTMENT -> R.string.med_stock_hint_adjustment
    }

    @StringRes
    fun pattern(kind: PatternKind): Int = when (kind) {
        PatternKind.DAILY -> R.string.med_pattern_daily
        PatternKind.WEEKDAYS -> R.string.med_pattern_weekdays
        PatternKind.EVERY_N -> R.string.med_pattern_every_n
    }

    @StringRes
    fun message(message: MedicationMessage): Int = when (message) {
        MedicationMessage.NOT_FOUND -> R.string.med_msg_not_found
        MedicationMessage.LOCKED -> R.string.med_msg_locked
        MedicationMessage.FAILED -> R.string.med_msg_failed
        MedicationMessage.LOG_NOT_FOUND -> R.string.med_log_not_found
        MedicationMessage.LOG_LOCKED -> R.string.med_log_locked
        MedicationMessage.LOG_FAILED -> R.string.med_log_failed
        MedicationMessage.STOCK_SAVED -> R.string.med_stock_saved
        MedicationMessage.REMOVE_LOCKED -> R.string.med_prn_remove_locked
        MedicationMessage.REMOVE_FAILED -> R.string.med_prn_remove_failed
    }

    /** The messages for what is wrong with an as-needed dose: its time and its amount, in that order. */
    fun asNeededIssues(issues: Set<MedicationIssue>): List<Int> = buildList {
        if (MedicationIssue.TIME_INVALID in issues) add(R.string.med_prn_issue_time)
        if (MedicationIssue.UNITS_INVALID in issues) add(R.string.med_prn_issue_amount)
    }

    /** The distinct messages for [issues], in a stable order. */
    fun issues(issues: Set<MedicationIssue>): List<Int> = MedicationIssue.entries.filter { it in issues }.map(::issue).distinct()

    @StringRes
    private fun issue(issue: MedicationIssue): Int = when (issue) {
        MedicationIssue.LABEL_INVALID -> R.string.med_issue_label
        MedicationIssue.UNIT_TEXT_INVALID -> R.string.med_issue_unit
        MedicationIssue.LEAD_DAYS_OUT_OF_RANGE -> R.string.med_issue_lead
        MedicationIssue.TIMES_INVALID -> R.string.med_issue_times
        MedicationIssue.PATTERN_INVALID -> R.string.med_issue_pattern
        MedicationIssue.DATE_RANGE_INVALID -> R.string.med_issue_dates
        MedicationIssue.DOSE_UNITS_INVALID -> R.string.med_issue_dose
        MedicationIssue.UNITS_INVALID -> R.string.med_issue_units
        else -> R.string.med_issue_other
    }
}

/** A fixed message after a write did not go through, or after a stock entry was added. */
enum class MedicationMessage { NOT_FOUND, LOCKED, FAILED, LOG_NOT_FOUND, LOG_LOCKED, LOG_FAILED, STOCK_SAVED, REMOVE_LOCKED, REMOVE_FAILED }
