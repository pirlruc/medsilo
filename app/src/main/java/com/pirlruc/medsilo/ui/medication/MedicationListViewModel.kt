package com.pirlruc.medsilo.ui.medication

import com.pirlruc.medsilo.domain.medication.Medication
import com.pirlruc.medsilo.ui.records.Load
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

/** The medicine list (CUI-ARCH-001). [Closed] is terminal: names are dropped when the vault closes. */
sealed interface MedicationListUiState {
    /** [medications] are active ones first, then archived ones. */
    data class Open(val medications: Load<List<Medication>> = Load.Loading) : MedicationListUiState

    data object Closed : MedicationListUiState
}

/**
 * Active and archived medicines of the open person. [data] is the session's own [MedicationData]; it is never looked
 * up again. A failed read shows Retry.
 */
class MedicationListViewModel(private val data: MedicationData) :
    MedicationScreenModel<MedicationListUiState>(MedicationListUiState.Open(), MedicationListUiState.Closed, data) {
    @Volatile
    private var reader: Job? = null

    init {
        read()
    }

    /** Reads the list again after a failure. */
    fun retry() {
        update { MedicationListUiState.Open() }
        read()
    }

    private fun read() {
        reader?.cancel()
        reader = track {
            data.observeMedications()
                .map<List<Medication>, Load<List<Medication>>> { Load.Ready(it) }
                .catch { emit(Load.Failed) }
                .collect { loaded -> update { MedicationListUiState.Open(loaded) } }
        }
    }
}
