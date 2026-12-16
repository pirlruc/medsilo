package com.pirlruc.medsilo.ui.appointments

import com.pirlruc.medsilo.data.AppointmentSaveResult
import com.pirlruc.medsilo.domain.appointment.Appointment
import com.pirlruc.medsilo.domain.appointment.AppointmentDraft
import com.pirlruc.medsilo.domain.appointment.AppointmentIssue
import com.pirlruc.medsilo.domain.appointment.AppointmentTime
import com.pirlruc.medsilo.domain.appointment.AppointmentValidator
import com.pirlruc.medsilo.domain.appointment.EventShare
import com.pirlruc.medsilo.domain.appointment.ReminderChoice
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * The appointment form. [id] and [revision] are null for a new appointment; [revision] is what an update must name.
 * [duration] is the typed text. [share] is kept as loaded: the calendar opt-ins are edited with the calendar screens.
 * [minuteOfDay] and [duration] are kept while [allDay] is on, so switching back does not lose them. [showIssues] turns
 * on after the first Save, so an untouched form is not shown as wrong.
 */
data class AppointmentForm(
    val id: String?,
    val revision: Int?,
    val dateEpochDay: Long,
    val allDay: Boolean,
    val minuteOfDay: Int,
    val duration: String,
    val zoneId: String,
    val reason: String = "",
    val provider: String = "",
    val place: String = "",
    val notes: String = "",
    val reminder: ReminderChoice = ReminderChoice.NONE,
    val share: EventShare = EventShare(),
    val showIssues: Boolean = false,
) {
    val isNew: Boolean get() = id == null
}

/** Builds forms and the draft they stand for. Pure. */
object AppointmentForms {
    const val DEFAULT_MINUTE: Int = 9 * 60
    const val DEFAULT_DURATION: Int = 30

    /** A new appointment: tomorrow at 09:00 for 30 minutes, in the device zone. */
    fun blank(today: LocalDate, zone: ZoneId): AppointmentForm =
        AppointmentForm(null, null, today.plusDays(1).toEpochDay(), false, DEFAULT_MINUTE, DEFAULT_DURATION.toString(), zone.id)

    fun of(appointment: Appointment): AppointmentForm {
        val time = appointment.time
        val timed = time as? AppointmentTime.Timed
        return AppointmentForm(
            id = appointment.id,
            revision = appointment.revision,
            dateEpochDay = time.date.toEpochDay(),
            allDay = timed == null,
            minuteOfDay = timed?.minuteOfDay ?: DEFAULT_MINUTE,
            duration = (timed?.durationMinutes ?: DEFAULT_DURATION).toString(),
            zoneId = time.zone.id,
            reason = appointment.reason.orEmpty(),
            provider = appointment.provider.orEmpty(),
            place = appointment.place.orEmpty(),
            notes = appointment.prepNotes.orEmpty(),
            reminder = appointment.reminder,
            share = appointment.share,
        )
    }

    /** The time [form] stands for. A zone this build cannot use becomes UTC, which the validator refuses. */
    fun time(form: AppointmentForm): AppointmentTime {
        val zone = AppointmentValidator.parseZone(form.zoneId) ?: ZoneOffset.UTC
        val date = LocalDate.ofEpochDay(form.dateEpochDay)
        return if (form.allDay) {
            AppointmentTime.AllDay(date, zone)
        } else {
            AppointmentTime.Timed(date, form.minuteOfDay, form.duration.trim().toIntOrNull() ?: 0, zone)
        }
    }

    fun draft(form: AppointmentForm): AppointmentDraft =
        AppointmentDraft(time(form), form.reason, form.provider, form.place, form.notes, form.share, form.reminder)

    fun issues(form: AppointmentForm): Set<AppointmentIssue> = AppointmentValidator.check(AppointmentValidator.clean(draft(form)))

    /** The gap or overlap note of the typed time, if any. */
    fun note(form: AppointmentForm): TimeNote? = AppointmentText.timeNote(time(form))
}

/** The appointment form screen (CUI-ARCH-001). [Closed] is terminal. */
sealed interface AppointmentEditUiState {
    data object Loading : AppointmentEditUiState

    data object Missing : AppointmentEditUiState

    /**
     * [issues] are what the repository would refuse; [note] is the gap or overlap note. [deviceZone] offers "Use this
     * phone's time zone" when it differs. [directMode] shows the event reminder choice. [busy] is true while a save runs.
     */
    data class Editing(
        val form: AppointmentForm,
        val issues: Set<AppointmentIssue>,
        val note: TimeNote?,
        val deviceZone: String,
        val directMode: Boolean = false,
        val busy: Boolean = false,
        val message: AppointmentMessage? = null,
    ) : AppointmentEditUiState

    /** [created] is true for the first save of a new appointment. */
    data class Saved(val id: String, val created: Boolean) : AppointmentEditUiState

    data object Closed : AppointmentEditUiState
}

/** Anything the form reducer handles. */
sealed interface AppointmentEditAction

/** What the person did on the form. */
sealed interface AppointmentEditEvent : AppointmentEditAction {
    data class SetDate(val epochDay: Long) : AppointmentEditEvent

    data class SetAllDay(val allDay: Boolean) : AppointmentEditEvent

    data class SetTime(val minuteOfDay: Int) : AppointmentEditEvent

    data class SetDuration(val text: String) : AppointmentEditEvent

    /** Re-bases the appointment on [zoneId], the device zone. */
    data class UseZone(val zoneId: String) : AppointmentEditEvent

    data class SetReason(val text: String) : AppointmentEditEvent

    data class SetProvider(val text: String) : AppointmentEditEvent

    data class SetPlace(val text: String) : AppointmentEditEvent

    data class SetNotes(val text: String) : AppointmentEditEvent

    data class SetReminder(val choice: ReminderChoice) : AppointmentEditEvent

    data object Save : AppointmentEditEvent

    /** After "Changed elsewhere": drop the edits and read the stored appointment again. */
    data object Reload : AppointmentEditEvent

    data object DismissMessage : AppointmentEditEvent
}

/** What came back from the database. */
sealed interface AppointmentEditResult : AppointmentEditAction {
    /** The form to start from; null when the appointment is gone. */
    data class Loaded(val form: AppointmentForm?, val deviceZone: String) : AppointmentEditResult

    data class DirectMode(val on: Boolean) : AppointmentEditResult

    /** [result] null: the save threw. */
    data class SaveDone(val result: AppointmentSaveResult?) : AppointmentEditResult
}

/** The one reducer of the appointment form. Pure; property-tested. */
object AppointmentEditReducer {
    fun reduce(state: AppointmentEditUiState, action: AppointmentEditAction): AppointmentEditUiState = when (state) {
        AppointmentEditUiState.Loading -> if (action is AppointmentEditResult.Loaded) loaded(action) else state
        is AppointmentEditUiState.Editing -> editing(state, action)
        else -> state
    }

    private fun loaded(action: AppointmentEditResult.Loaded): AppointmentEditUiState =
        action.form?.let { editingOf(it, action.deviceZone) } ?: AppointmentEditUiState.Missing

    private fun editingOf(form: AppointmentForm, deviceZone: String) =
        AppointmentEditUiState.Editing(form, AppointmentForms.issues(form), AppointmentForms.note(form), deviceZone)

    private fun editing(state: AppointmentEditUiState.Editing, action: AppointmentEditAction): AppointmentEditUiState = when (action) {
        is AppointmentEditResult.DirectMode -> state.copy(directMode = action.on)
        is AppointmentEditResult.SaveDone -> saved(state, action.result)
        is AppointmentEditResult.Loaded -> state
        is AppointmentEditEvent -> if (state.busy) state else event(state, action)
    }

    private fun event(state: AppointmentEditUiState.Editing, event: AppointmentEditEvent): AppointmentEditUiState {
        val next = field(state.form, event) ?: return command(state, event)
        return state.copy(form = next, issues = AppointmentForms.issues(next), note = AppointmentForms.note(next))
    }

    /** The form after a field event; null for a command. */
    private fun field(form: AppointmentForm, event: AppointmentEditEvent): AppointmentForm? = when (event) {
        is AppointmentEditEvent.SetDate -> form.copy(dateEpochDay = event.epochDay)
        is AppointmentEditEvent.SetAllDay -> form.copy(allDay = event.allDay)
        is AppointmentEditEvent.SetTime -> form.copy(minuteOfDay = event.minuteOfDay)
        is AppointmentEditEvent.SetDuration -> form.copy(duration = event.text)
        is AppointmentEditEvent.UseZone -> form.copy(zoneId = event.zoneId)
        else -> text(form, event)
    }

    private fun text(form: AppointmentForm, event: AppointmentEditEvent): AppointmentForm? = when (event) {
        is AppointmentEditEvent.SetReason -> form.copy(reason = event.text)
        is AppointmentEditEvent.SetProvider -> form.copy(provider = event.text)
        is AppointmentEditEvent.SetPlace -> form.copy(place = event.text)
        is AppointmentEditEvent.SetNotes -> form.copy(notes = event.text)
        is AppointmentEditEvent.SetReminder -> form.copy(reminder = event.choice)
        else -> null
    }

    private fun command(state: AppointmentEditUiState.Editing, event: AppointmentEditEvent): AppointmentEditUiState = when (event) {
        AppointmentEditEvent.Save -> state.copy(form = state.form.copy(showIssues = true), busy = state.issues.isEmpty(), message = null)
        AppointmentEditEvent.Reload -> if (state.form.isNew) state else AppointmentEditUiState.Loading
        AppointmentEditEvent.DismissMessage -> state.copy(message = null)
        else -> state
    }

    private fun saved(state: AppointmentEditUiState.Editing, result: AppointmentSaveResult?): AppointmentEditUiState = when (result) {
        is AppointmentSaveResult.Saved -> AppointmentEditUiState.Saved(result.id, state.form.isNew)
        is AppointmentSaveResult.Invalid -> state.copy(issues = state.issues + result.issues, busy = false)
        AppointmentSaveResult.Changed -> state.copy(message = AppointmentMessage.CHANGED, busy = false)
        AppointmentSaveResult.NotFound -> state.copy(message = AppointmentMessage.NOT_FOUND, busy = false)
        AppointmentSaveResult.Locked -> state.copy(message = AppointmentMessage.LOCKED, busy = false)
        null -> state.copy(message = AppointmentMessage.FAILED, busy = false)
    }
}
