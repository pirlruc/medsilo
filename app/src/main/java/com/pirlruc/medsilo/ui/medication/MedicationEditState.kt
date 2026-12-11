package com.pirlruc.medsilo.ui.medication

import com.pirlruc.medsilo.data.DeleteResult
import com.pirlruc.medsilo.data.MedicationSaveResult
import com.pirlruc.medsilo.domain.medication.DoseSchedule
import com.pirlruc.medsilo.domain.medication.Medication
import com.pirlruc.medsilo.domain.medication.MedicationIssue
import com.pirlruc.medsilo.domain.medication.MedicationValidator

/**
 * The medicine form. [leadDays] is the typed text; [showIssues] turns on after the first Save so an empty form is not
 * shown as wrong. [isNew] is true until the medicine is first saved. [remindersEnabled] is the per-medicine reminder
 * switch; it only matters for a scheduled medicine.
 */
data class MedicationForm(
    val id: String,
    val isNew: Boolean,
    val label: String,
    val unitText: String,
    val asNeeded: Boolean,
    val leadDays: String,
    val archived: Boolean,
    val showIssues: Boolean = false,
    val remindersEnabled: Boolean = true,
)

/** The medicine form screen (CUI-ARCH-001). [Closed] is terminal. */
sealed interface MedicationEditUiState {
    data object Loading : MedicationEditUiState

    data object Missing : MedicationEditUiState

    /**
     * [issues] are what the repository would refuse. [busy] is true while a save or delete runs. [schedules] of an
     * existing medicine are shown below the form.
     */
    data class Editing(
        val form: MedicationForm,
        val issues: Set<MedicationIssue>,
        val schedules: List<DoseSchedule> = emptyList(),
        val message: MedicationMessage? = null,
        val busy: Boolean = false,
        val confirmDelete: Boolean = false,
    ) : MedicationEditUiState

    /** [created] is true for the first save of a new medicine. */
    data class Saved(val id: String, val created: Boolean) : MedicationEditUiState

    data object Deleted : MedicationEditUiState

    data object Closed : MedicationEditUiState
}

/** Anything the medicine form reducer handles. */
sealed interface MedicationEditAction

/** What the person did on the form. */
sealed interface MedicationEditEvent : MedicationEditAction {
    data class SetLabel(val text: String) : MedicationEditEvent

    data class SetUnit(val text: String) : MedicationEditEvent

    data class SetAsNeeded(val asNeeded: Boolean) : MedicationEditEvent

    data class SetLeadDays(val text: String) : MedicationEditEvent

    data class SetArchived(val archived: Boolean) : MedicationEditEvent

    data class SetReminders(val enabled: Boolean) : MedicationEditEvent

    data object Save : MedicationEditEvent

    data object AskDelete : MedicationEditEvent

    data object DismissDelete : MedicationEditEvent

    data object ConfirmDelete : MedicationEditEvent

    data object DismissMessage : MedicationEditEvent
}

/** What came back from the database. */
sealed interface MedicationEditResult : MedicationEditAction {
    /** The form to start from; null when the medicine is gone. */
    data class Loaded(val form: MedicationForm?) : MedicationEditResult

    data class SchedulesLoaded(val schedules: List<DoseSchedule>) : MedicationEditResult

    /** [result] null: the save threw. */
    data class SaveDone(val result: MedicationSaveResult?) : MedicationEditResult

    /** [result] null: the delete threw. */
    data class DeleteDone(val result: DeleteResult?) : MedicationEditResult
}

/** Builds forms and the medicine they stand for. Pure. */
object MedicationForms {
    /** A new medicine with id [id] and the default refill lead. */
    fun blank(id: String): MedicationForm =
        MedicationForm(id, true, "", "", asNeeded = false, leadDays = Medication.DEFAULT_REFILL_LEAD_DAYS.toString(), archived = false)

    fun of(medication: Medication): MedicationForm = MedicationForm(
        medication.id,
        false,
        medication.label,
        medication.doseUnitsText,
        medication.asNeeded,
        medication.refillLeadDays.toString(),
        medication.archived,
        remindersEnabled = medication.remindersEnabled,
    )

    /** The medicine [form] stands for; text is trimmed and a lead that is not a number is out of range. */
    fun medication(form: MedicationForm): Medication = Medication(
        id = form.id,
        label = form.label.trim(),
        doseUnitsText = form.unitText.trim(),
        archived = form.archived,
        asNeeded = form.asNeeded,
        refillLeadDays = form.leadDays.trim().toIntOrNull() ?: 0,
        remindersEnabled = form.remindersEnabled,
    )

    fun issues(form: MedicationForm): Set<MedicationIssue> = MedicationValidator.check(medication(form))
}

/** The one reducer of the medicine form. Pure. */
object MedicationEditReducer {
    fun reduce(state: MedicationEditUiState, action: MedicationEditAction): MedicationEditUiState = when (state) {
        MedicationEditUiState.Loading -> if (action is MedicationEditResult.Loaded) loaded(action.form) else state
        is MedicationEditUiState.Editing -> editing(state, action)
        else -> state
    }

    private fun loaded(form: MedicationForm?): MedicationEditUiState =
        form?.let { MedicationEditUiState.Editing(it, MedicationForms.issues(it)) } ?: MedicationEditUiState.Missing

    private fun editing(state: MedicationEditUiState.Editing, action: MedicationEditAction): MedicationEditUiState = when (action) {
        is MedicationEditResult.SchedulesLoaded -> state.copy(schedules = action.schedules)
        is MedicationEditResult.SaveDone -> saved(state, action.result)
        is MedicationEditResult.DeleteDone -> deleted(state, action.result)
        is MedicationEditEvent -> if (state.busy) state else event(state, action)
        is MedicationEditResult.Loaded -> state
    }

    private fun event(state: MedicationEditUiState.Editing, event: MedicationEditEvent): MedicationEditUiState {
        val form = state.form
        val next = when (event) {
            is MedicationEditEvent.SetLabel -> form.copy(label = event.text)
            is MedicationEditEvent.SetUnit -> form.copy(unitText = event.text)
            is MedicationEditEvent.SetAsNeeded -> form.copy(asNeeded = event.asNeeded)
            is MedicationEditEvent.SetLeadDays -> form.copy(leadDays = event.text)
            is MedicationEditEvent.SetArchived -> form.copy(archived = event.archived)
            is MedicationEditEvent.SetReminders -> form.copy(remindersEnabled = event.enabled)
            else -> return command(state, event)
        }
        return state.copy(form = next, issues = MedicationForms.issues(next))
    }

    private fun command(state: MedicationEditUiState.Editing, event: MedicationEditEvent): MedicationEditUiState = when (event) {
        MedicationEditEvent.Save -> state.copy(form = state.form.copy(showIssues = true), busy = state.issues.isEmpty(), message = null)
        MedicationEditEvent.AskDelete -> state.copy(confirmDelete = !state.form.isNew)
        MedicationEditEvent.DismissDelete -> state.copy(confirmDelete = false)
        MedicationEditEvent.ConfirmDelete -> state.copy(confirmDelete = false, busy = state.confirmDelete, message = null)
        MedicationEditEvent.DismissMessage -> state.copy(message = null)
        else -> state
    }

    private fun saved(state: MedicationEditUiState.Editing, result: MedicationSaveResult?): MedicationEditUiState = when (result) {
        MedicationSaveResult.Saved -> MedicationEditUiState.Saved(state.form.id, state.form.isNew)
        is MedicationSaveResult.Invalid -> state.copy(issues = state.issues + result.issues, busy = false)
        else -> state.copy(message = result.failure(), busy = false)
    }

    private fun deleted(state: MedicationEditUiState.Editing, result: DeleteResult?): MedicationEditUiState = when (result) {
        DeleteResult.Deleted, DeleteResult.NotFound -> MedicationEditUiState.Deleted
        DeleteResult.Locked -> state.copy(message = MedicationMessage.LOCKED, busy = false)
        null -> state.copy(message = MedicationMessage.FAILED, busy = false)
    }
}
