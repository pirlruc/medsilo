package com.pirlruc.medsilo.ui.medication

import com.pirlruc.medsilo.data.DeleteResult
import com.pirlruc.medsilo.data.DoseHistoryEntry
import com.pirlruc.medsilo.domain.medication.Medication
import com.pirlruc.medsilo.ui.records.Load
import com.pirlruc.medsilo.ui.records.guarded
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine

/** One medicine's recorded doses; [medication] null when it is gone. */
data class HistoryView(val medication: Medication?, val entries: List<DoseHistoryEntry>)

/**
 * The dose history screen (CUI-ARCH-001). [confirmRemove] is the id of the as-needed dose the person asked to remove;
 * [busy] while that write is in flight. [Closed] is terminal.
 */
sealed interface DoseHistoryUiState {
    data class Open(
        val view: Load<HistoryView> = Load.Loading,
        val confirmRemove: String? = null,
        val busy: Boolean = false,
        val message: MedicationMessage? = null,
    ) : DoseHistoryUiState

    data object Closed : DoseHistoryUiState
}

/** What the person did on the history screen. */
sealed interface DoseHistoryEvent {
    data object Retry : DoseHistoryEvent

    /** Opens the confirmation for the as-needed dose [id]. */
    data class AskRemove(val id: String) : DoseHistoryEvent

    data object DismissRemove : DoseHistoryEvent

    data object ConfirmRemove : DoseHistoryEvent

    data object DismissMessage : DoseHistoryEvent
}

/**
 * What was recorded for [medicationId], newest first, and where it was recorded (the app or a reminder action). An
 * as-needed dose can be removed after a confirmation; a planned dose's outcome cannot. Reads and writes [data], the
 * session's own [MedicationData].
 */
class DoseHistoryViewModel(private val medicationId: String, private val data: MedicationData) :
    MedicationScreenModel<DoseHistoryUiState>(DoseHistoryUiState.Open(), DoseHistoryUiState.Closed, data) {
    @Volatile
    private var reader: Job? = null

    init {
        read()
    }

    fun onEvent(event: DoseHistoryEvent) {
        when (event) {
            DoseHistoryEvent.Retry -> {
                open { it.copy(view = Load.Loading) }
                read()
            }
            is DoseHistoryEvent.AskRemove -> open { if (it.busy) it else it.copy(confirmRemove = event.id, message = null) }
            DoseHistoryEvent.DismissRemove -> open { if (it.busy) it else it.copy(confirmRemove = null) }
            DoseHistoryEvent.ConfirmRemove -> remove()
            DoseHistoryEvent.DismissMessage -> open { it.copy(message = null) }
        }
    }

    private fun remove() {
        val (before, after) = open { if (it.busy || it.confirmRemove == null) it else it.copy(busy = true) }
        if (before !is DoseHistoryUiState.Open || after !is DoseHistoryUiState.Open || before.busy || !after.busy) return
        val id = checkNotNull(after.confirmRemove)
        track {
            val result = guarded { data.removeAsNeeded(id) }
            open { it.copy(confirmRemove = null, busy = false, message = failure(result)) }
        }
    }

    /** Already gone is the same as removed: nothing is shown. */
    private fun failure(result: DeleteResult?): MedicationMessage? = when (result) {
        DeleteResult.Deleted, DeleteResult.NotFound -> null
        DeleteResult.Locked -> MedicationMessage.REMOVE_LOCKED
        null -> MedicationMessage.REMOVE_FAILED
    }

    private fun read() {
        reader?.cancel()
        val views: Flow<Load<HistoryView>> = combine(data.observeMedications(), data.observeHistory(medicationId)) { meds, entries ->
            Load.Ready(HistoryView(meds.firstOrNull { it.id == medicationId }, entries))
        }
        reader = track { views.catch { emit(Load.Failed) }.collect { loaded -> open { it.copy(view = loaded) } } }
    }

    private fun open(transform: (DoseHistoryUiState.Open) -> DoseHistoryUiState.Open) = update { state ->
        if (state is DoseHistoryUiState.Open) transform(state) else state
    }
}
