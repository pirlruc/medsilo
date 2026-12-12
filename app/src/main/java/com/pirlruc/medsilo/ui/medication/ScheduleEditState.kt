package com.pirlruc.medsilo.ui.medication

import com.pirlruc.medsilo.data.MedicationSaveResult
import com.pirlruc.medsilo.domain.medication.DoseSchedule
import com.pirlruc.medsilo.domain.medication.MedicationIssue
import com.pirlruc.medsilo.domain.medication.MedicationValidator
import com.pirlruc.medsilo.domain.medication.SchedulePattern
import java.math.BigDecimal
import java.time.DayOfWeek

/** Which kind of day pattern the schedule form shows. */
enum class PatternKind { DAILY, WEEKDAYS, EVERY_N }

/**
 * The schedule form. [everyN] and [dose] are typed text. [anchor] is the counting day of a stored every-N-days
 * schedule; null means "counted from [startDay]", and changing the start day sets it back to null.
 */
data class ScheduleForm(
    val id: String,
    val medicationId: String,
    val isNew: Boolean,
    val kind: PatternKind,
    val weekdays: Set<DayOfWeek>,
    val everyN: String,
    val anchor: Long?,
    val times: List<Int>,
    val startDay: Long,
    val endDay: Long?,
    val dose: String,
    val showIssues: Boolean = false,
)

/** The schedule editor (CUI-ARCH-001). [Closed] is terminal. */
sealed interface ScheduleEditUiState {
    data object Loading : ScheduleEditUiState

    data object Missing : ScheduleEditUiState

    /** [today] is the local day "Remove" ends the schedule after. */
    data class Editing(
        val form: ScheduleForm,
        val issues: Set<MedicationIssue>,
        val today: Long,
        val message: MedicationMessage? = null,
        val busy: Boolean = false,
        val confirmRemove: Boolean = false,
    ) : ScheduleEditUiState

    data object Saved : ScheduleEditUiState

    data object Closed : ScheduleEditUiState
}

/** Anything the schedule reducer handles. */
sealed interface ScheduleEditAction

/** What the person did on the form. */
sealed interface ScheduleEditEvent : ScheduleEditAction {
    data class SetKind(val kind: PatternKind) : ScheduleEditEvent

    data class ToggleDay(val day: DayOfWeek) : ScheduleEditEvent

    data class SetEveryN(val text: String) : ScheduleEditEvent

    /** Adds a time of day; a time already listed is not added twice. */
    data class AddTime(val minute: Int) : ScheduleEditEvent

    data class RemoveTime(val minute: Int) : ScheduleEditEvent

    data class SetStart(val day: Long) : ScheduleEditEvent

    /** [day] null: no end. */
    data class SetEnd(val day: Long?) : ScheduleEditEvent

    data class SetDose(val text: String) : ScheduleEditEvent

    data object Save : ScheduleEditEvent

    data object AskRemove : ScheduleEditEvent

    data object DismissRemove : ScheduleEditEvent

    data object ConfirmRemove : ScheduleEditEvent

    data object DismissMessage : ScheduleEditEvent
}

/** What came back from the database. */
sealed interface ScheduleEditResult : ScheduleEditAction {
    /** The form to start from; null when the schedule is gone. */
    data class Loaded(val form: ScheduleForm?, val today: Long) : ScheduleEditResult

    /** [result] null: the write threw. */
    data class WriteDone(val result: MedicationSaveResult?) : ScheduleEditResult
}

/** Builds schedule forms and the schedule they stand for. Pure. */
object ScheduleForms {
    /** First time of day offered for a new schedule (08:00). */
    const val DEFAULT_MINUTE: Int = 8 * 60

    /** A new daily schedule at 08:00 from [today], one stock unit each time. */
    fun blank(id: String, medicationId: String, today: Long): ScheduleForm =
        ScheduleForm(id, medicationId, true, PatternKind.DAILY, emptySet(), "2", null, listOf(DEFAULT_MINUTE), today, null, "1")

    fun of(schedule: DoseSchedule): ScheduleForm {
        val base = ScheduleForm(
            schedule.id, schedule.medicationId, false, PatternKind.DAILY, emptySet(), "2", null,
            schedule.timesMinutes, schedule.startDay, schedule.endDay, MedicationText.units(schedule.doseUnits),
        )
        return when (val p = schedule.pattern) {
            SchedulePattern.Daily -> base
            is SchedulePattern.Weekdays -> base.copy(kind = PatternKind.WEEKDAYS, weekdays = p.days)
            is SchedulePattern.EveryNDays -> base.copy(kind = PatternKind.EVERY_N, everyN = p.n.toString(), anchor = p.anchorEpochDay)
        }
    }

    /** The schedule [form] stands for. Text that is not a number becomes a value the validator refuses. */
    fun schedule(form: ScheduleForm): DoseSchedule = DoseSchedule(
        id = form.id,
        medicationId = form.medicationId,
        timesMinutes = form.times.distinct().sorted(),
        pattern = pattern(form),
        startDay = form.startDay,
        endDay = form.endDay,
        doseUnits = decimal(form.dose) ?: BigDecimal.ZERO,
    )

    fun issues(form: ScheduleForm): Set<MedicationIssue> = MedicationValidator.check(schedule(form))

    /** The inclusive end day "Remove" sets: after today, or the start day when the schedule has not started yet. */
    fun removeEnd(form: ScheduleForm, today: Long): Long = maxOf(today, form.startDay)

    /** [text] as a decimal, accepting a comma as the separator; null when it is not a number. */
    fun decimal(text: String): BigDecimal? = text.trim().replace(',', '.').toBigDecimalOrNull()

    private fun pattern(form: ScheduleForm): SchedulePattern = when (form.kind) {
        PatternKind.DAILY -> SchedulePattern.Daily
        PatternKind.WEEKDAYS -> SchedulePattern.Weekdays(form.weekdays)
        PatternKind.EVERY_N -> SchedulePattern.EveryNDays(form.everyN.trim().toIntOrNull() ?: 0, form.anchor ?: form.startDay)
    }
}

/** The one reducer of the schedule editor. Pure. */
object ScheduleEditReducer {
    fun reduce(state: ScheduleEditUiState, action: ScheduleEditAction): ScheduleEditUiState = when (state) {
        ScheduleEditUiState.Loading -> if (action is ScheduleEditResult.Loaded) loaded(action) else state
        is ScheduleEditUiState.Editing -> editing(state, action)
        else -> state
    }

    private fun loaded(action: ScheduleEditResult.Loaded): ScheduleEditUiState =
        action.form?.let { ScheduleEditUiState.Editing(it, ScheduleForms.issues(it), action.today) } ?: ScheduleEditUiState.Missing

    private fun editing(state: ScheduleEditUiState.Editing, action: ScheduleEditAction): ScheduleEditUiState = when (action) {
        is ScheduleEditResult.WriteDone -> written(state, action.result)
        is ScheduleEditEvent -> if (state.busy) state else event(state, action)
        is ScheduleEditResult.Loaded -> state
    }

    private fun event(state: ScheduleEditUiState.Editing, event: ScheduleEditEvent): ScheduleEditUiState {
        val next = field(state.form, event) ?: return command(state, event)
        return state.copy(form = next, issues = ScheduleForms.issues(next))
    }

    private fun field(form: ScheduleForm, event: ScheduleEditEvent): ScheduleForm? = when (event) {
        is ScheduleEditEvent.AddTime -> form.copy(
            times = (form.times + event.minute).distinct().sorted().take(MedicationValidator.MAX_TIMES),
        )
        is ScheduleEditEvent.RemoveTime -> form.copy(times = form.times - event.minute)
        is ScheduleEditEvent.SetStart -> form.copy(startDay = event.day, anchor = null)
        is ScheduleEditEvent.SetEnd -> form.copy(endDay = event.day)
        is ScheduleEditEvent.SetDose -> form.copy(dose = event.text)
        else -> patternField(form, event)
    }

    private fun patternField(form: ScheduleForm, event: ScheduleEditEvent): ScheduleForm? = when (event) {
        is ScheduleEditEvent.SetKind -> form.copy(kind = event.kind)
        is ScheduleEditEvent.ToggleDay -> form.copy(weekdays = toggled(form.weekdays, event.day))
        is ScheduleEditEvent.SetEveryN -> form.copy(everyN = event.text)
        else -> null
    }

    private fun toggled(days: Set<DayOfWeek>, day: DayOfWeek): Set<DayOfWeek> = if (day in days) days - day else days + day

    private fun command(state: ScheduleEditUiState.Editing, event: ScheduleEditEvent): ScheduleEditUiState = when (event) {
        ScheduleEditEvent.Save -> state.copy(form = state.form.copy(showIssues = true), busy = state.issues.isEmpty(), message = null)
        ScheduleEditEvent.AskRemove -> state.copy(confirmRemove = !state.form.isNew)
        ScheduleEditEvent.DismissRemove -> state.copy(confirmRemove = false)
        ScheduleEditEvent.ConfirmRemove -> state.copy(confirmRemove = false, busy = state.confirmRemove, message = null)
        ScheduleEditEvent.DismissMessage -> state.copy(message = null)
        else -> state
    }

    private fun written(state: ScheduleEditUiState.Editing, result: MedicationSaveResult?): ScheduleEditUiState = when (result) {
        MedicationSaveResult.Saved -> ScheduleEditUiState.Saved
        is MedicationSaveResult.Invalid -> state.copy(
            form = state.form.copy(showIssues = true),
            issues = state.issues + result.issues,
            busy = false,
        )
        else -> state.copy(message = result.failure(), busy = false)
    }
}
