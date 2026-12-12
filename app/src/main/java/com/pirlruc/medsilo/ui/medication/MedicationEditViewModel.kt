package com.pirlruc.medsilo.ui.medication

import com.pirlruc.medsilo.domain.medication.DoseSchedule
import com.pirlruc.medsilo.domain.medication.Medication
import com.pirlruc.medsilo.ui.records.guarded
import java.util.UUID
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * Add a medicine ([medicationId] null) or edit one (CUI-ARCH-001): name, stock unit, as needed, refill lead, archive,
 * and delete after a confirmation. The draft lives in [state] only, never in `SavedStateHandle` or the route. Writes go
 * to [data], the session's own [MedicationData]; when the vault closes the state becomes Closed for good.
 */
class MedicationEditViewModel(
    medicationId: String?,
    private val data: MedicationData,
    newId: () -> String = { UUID.randomUUID().toString() },
) : MedicationScreenModel<MedicationEditUiState>(MedicationEditUiState.Loading, MedicationEditUiState.Closed, data) {
    init {
        if (medicationId == null) {
            dispatch(MedicationEditResult.Loaded(MedicationForms.blank(newId())))
        } else {
            // One job, form first: the reducer ignores schedules while Loading, and a freshly opened database answers
            // two parallel reads in any order, so schedules read beside the form could arrive first and be lost.
            track {
                val form = load(medicationId)
                dispatch(MedicationEditResult.Loaded(form))
                if (form != null) {
                    data.observeSchedules(medicationId).catch { emit(emptyList<DoseSchedule>()) }
                        .collect { dispatch(MedicationEditResult.SchedulesLoaded(it)) }
                }
            }
        }
    }

    private suspend fun load(id: String): MedicationForm? = data.observeMedications()
        .map<List<Medication>, Medication?> { list -> list.firstOrNull { it.id == id } }
        .catch { emit(null) }
        .first()
        ?.let(MedicationForms::of)

    fun onEvent(event: MedicationEditEvent) {
        val (before, after) = dispatch(event)
        if (before !is MedicationEditUiState.Editing || after !is MedicationEditUiState.Editing || before.busy || !after.busy) return
        if (event == MedicationEditEvent.Save) {
            val medication = MedicationForms.medication(after.form)
            track { dispatch(MedicationEditResult.SaveDone(guarded { data.saveMedication(medication) })) }
        } else {
            val id = after.form.id
            track { dispatch(MedicationEditResult.DeleteDone(guarded { data.deleteMedication(id) })) }
        }
    }

    private fun dispatch(action: MedicationEditAction) = update { MedicationEditReducer.reduce(it, action) }
}
