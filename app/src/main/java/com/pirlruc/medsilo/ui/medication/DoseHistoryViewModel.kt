package com.pirlruc.medsilo.ui.medication

import com.pirlruc.medsilo.data.DoseHistoryEntry
import com.pirlruc.medsilo.domain.medication.Medication
import com.pirlruc.medsilo.ui.records.Load
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine

/** One medicine's recorded doses; [medication] null when it is gone. */
data class HistoryView(val medication: Medication?, val entries: List<DoseHistoryEntry>)

/** The dose history screen (CUI-ARCH-001). [Closed] is terminal. */
sealed interface DoseHistoryUiState {
    data class Open(val view: Load<HistoryView> = Load.Loading) : DoseHistoryUiState

    data object Closed : DoseHistoryUiState
}

/**
 * What was recorded for [medicationId], newest planned dose first, and where it was recorded (the app or a reminder
 * action). Reads [data], the session's own [MedicationData].
 */
class DoseHistoryViewModel(private val medicationId: String, private val data: MedicationData) :
    MedicationScreenModel<DoseHistoryUiState>(DoseHistoryUiState.Open(), DoseHistoryUiState.Closed, data) {
    @Volatile
    private var reader: Job? = null

    init {
        read()
    }

    /** Reads the history again after a failure. */
    fun retry() {
        update { DoseHistoryUiState.Open() }
        read()
    }

    private fun read() {
        reader?.cancel()
        val views: Flow<Load<HistoryView>> = combine(data.observeMedications(), data.observeHistory(medicationId)) { meds, entries ->
            Load.Ready(HistoryView(meds.firstOrNull { it.id == medicationId }, entries))
        }
        reader = track { views.catch { emit(Load.Failed) }.collect { loaded -> update { DoseHistoryUiState.Open(loaded) } } }
    }
}
