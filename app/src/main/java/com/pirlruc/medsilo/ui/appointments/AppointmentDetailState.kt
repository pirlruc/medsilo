package com.pirlruc.medsilo.ui.appointments

import com.pirlruc.medsilo.data.AppointmentSaveResult
import com.pirlruc.medsilo.domain.appointment.Appointment
import com.pirlruc.medsilo.domain.appointment.AppointmentStatus

/**
 * One appointment as the detail shows it. [recordId] is the visit record made from it; [past] is true once it has ended
 * (decided at read time); [otherZone] is true when its zone is not the device's, so the zone is named.
 */
data class AppointmentView(val appointment: Appointment, val recordId: String?, val past: Boolean, val otherZone: Boolean) {
    val cancelled: Boolean get() = appointment.status == AppointmentStatus.CANCELLED

    /** "Record this visit" is offered for a past appointment that took place and has no record yet. */
    val canRecordVisit: Boolean get() = past && !cancelled && recordId == null
}

/** Which confirmation the detail shows. [DELETE_ANYWAY] follows a delete whose calendar event could not be removed. */
enum class DetailConfirm { CANCEL, DELETE, DELETE_ANYWAY }

/** The appointment detail (CUI-ARCH-001). [Closed] is terminal. */
sealed interface AppointmentDetailUiState {
    data object Loading : AppointmentDetailUiState

    /** Reading failed; Retry reads again. */
    data object Failed : AppointmentDetailUiState

    data object Missing : AppointmentDetailUiState

    /**
     * [busy] is true while a cancel or delete runs. [calendar] is the calendar section. [removeOnCancel] is the "Remove it
     * from the calendar too" box of the cancel dialog, checked by default.
     */
    data class Shown(
        val view: AppointmentView,
        val confirm: DetailConfirm? = null,
        val busy: Boolean = false,
        val message: AppointmentMessage? = null,
        val calendar: CalendarPanel = CalendarPanel(),
        val removeOnCancel: Boolean = true,
    ) : AppointmentDetailUiState

    /** The delete went through; the screen leaves. */
    data object Deleted : AppointmentDetailUiState

    data object Closed : AppointmentDetailUiState
}

/** Anything the detail reducer handles. */
sealed interface AppointmentDetailAction

/** What the person did on the detail. */
sealed interface AppointmentDetailEvent : AppointmentDetailAction {
    data object AskCancel : AppointmentDetailEvent

    data object AskDelete : AppointmentDetailEvent

    data object DismissConfirm : AppointmentDetailEvent

    data object ConfirmCancel : AppointmentDetailEvent

    data object ConfirmDelete : AppointmentDetailEvent

    /** Deletes without the calendar step, after a delete whose event could not be removed. */
    data object ConfirmDeleteAnyway : AppointmentDetailEvent

    data object ToggleRemoveOnCancel : AppointmentDetailEvent

    data object DismissMessage : AppointmentDetailEvent

    data object Retry : AppointmentDetailEvent
}

/** What came back from the database. */
sealed interface AppointmentDetailResult : AppointmentDetailAction {
    /** [view] null: the appointment does not exist. */
    data class Loaded(val view: AppointmentView?) : AppointmentDetailResult

    data object LoadFailed : AppointmentDetailResult

    /** [result] null: the cancel threw. */
    data class CancelDone(val result: AppointmentSaveResult?) : AppointmentDetailResult

    /** [outcome] null: the delete threw. */
    data class DeleteDone(val outcome: DeleteOutcome?) : AppointmentDetailResult
}

/** The one reducer of the detail. Pure. */
object AppointmentDetailReducer {
    fun reduce(state: AppointmentDetailUiState, action: AppointmentDetailAction): AppointmentDetailUiState = when (state) {
        AppointmentDetailUiState.Loading -> loading(state, action)
        AppointmentDetailUiState.Failed -> if (action == AppointmentDetailEvent.Retry) AppointmentDetailUiState.Loading else state
        is AppointmentDetailUiState.Shown -> shown(state, action)
        else -> state
    }

    private fun loading(state: AppointmentDetailUiState, action: AppointmentDetailAction): AppointmentDetailUiState = when (action) {
        is AppointmentDetailResult.Loaded -> action.view?.let { AppointmentDetailUiState.Shown(it) } ?: AppointmentDetailUiState.Missing
        AppointmentDetailResult.LoadFailed -> AppointmentDetailUiState.Failed
        else -> state
    }

    private fun shown(state: AppointmentDetailUiState.Shown, action: AppointmentDetailAction): AppointmentDetailUiState = when (action) {
        is CalendarPanelAction -> state.copy(calendar = CalendarPanelReducer.reduce(state.calendar, action))
        is AppointmentDetailResult.Loaded -> loaded(state, action.view)
        AppointmentDetailResult.LoadFailed -> AppointmentDetailUiState.Failed
        is AppointmentDetailResult.CancelDone -> cancelled(state, action.result)
        is AppointmentDetailResult.DeleteDone -> deleted(state, action.outcome)
        is AppointmentDetailEvent -> if (state.busy) state else event(state, action)
    }

    /** While a delete runs the row disappears before the delete returns; the result decides. */
    private fun loaded(state: AppointmentDetailUiState.Shown, view: AppointmentView?): AppointmentDetailUiState = when {
        view != null -> state.copy(view = view)
        state.busy -> state
        else -> AppointmentDetailUiState.Missing
    }

    /** The confirmations, and the dialog each one belongs to. */
    private val confirms: Map<AppointmentDetailEvent, DetailConfirm> = mapOf(
        AppointmentDetailEvent.ConfirmCancel to DetailConfirm.CANCEL,
        AppointmentDetailEvent.ConfirmDelete to DetailConfirm.DELETE,
        AppointmentDetailEvent.ConfirmDeleteAnyway to DetailConfirm.DELETE_ANYWAY,
    )

    private fun event(state: AppointmentDetailUiState.Shown, event: AppointmentDetailEvent): AppointmentDetailUiState {
        confirms[event]?.let { return confirmed(state, it) }
        return when (event) {
            AppointmentDetailEvent.AskCancel -> state.copy(confirm = if (state.view.cancelled) null else DetailConfirm.CANCEL)
            AppointmentDetailEvent.AskDelete -> state.copy(confirm = DetailConfirm.DELETE)
            AppointmentDetailEvent.DismissConfirm -> state.copy(confirm = null)
            AppointmentDetailEvent.ToggleRemoveOnCancel -> state.copy(removeOnCancel = !state.removeOnCancel)
            AppointmentDetailEvent.DismissMessage -> state.copy(message = null)
            // Calendar events go to the panel reducer above; Retry means nothing once shown.
            else -> state
        }
    }

    /** Starts the work only when [which] is the confirmation on screen, so a stray tap does nothing. */
    private fun confirmed(state: AppointmentDetailUiState.Shown, which: DetailConfirm) =
        state.copy(confirm = null, busy = state.confirm == which, message = null)

    /** A missing appointment counts as deleted; a blocked calendar step offers "Delete anyway". */
    private fun deleted(state: AppointmentDetailUiState.Shown, outcome: DeleteOutcome?): AppointmentDetailUiState = when (outcome) {
        DeleteOutcome.DELETED, DeleteOutcome.MISSING -> AppointmentDetailUiState.Deleted
        DeleteOutcome.CALENDAR_BLOCKED -> state.copy(busy = false, confirm = DetailConfirm.DELETE_ANYWAY)
        DeleteOutcome.NOT_DONE, null -> state.copy(busy = false, message = AppointmentMessage.NOT_DONE)
    }

    private fun cancelled(state: AppointmentDetailUiState.Shown, result: AppointmentSaveResult?): AppointmentDetailUiState = when (result) {
        is AppointmentSaveResult.Saved -> state.copy(busy = false)
        AppointmentSaveResult.NotFound -> AppointmentDetailUiState.Missing
        AppointmentSaveResult.Changed -> state.copy(busy = false, message = AppointmentMessage.CANCEL_CHANGED)
        else -> state.copy(busy = false, message = AppointmentMessage.NOT_DONE)
    }
}
