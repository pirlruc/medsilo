package com.pirlruc.medsilo.ui.medication

import com.pirlruc.medsilo.domain.medication.DoseSchedule
import com.pirlruc.medsilo.domain.medication.ScheduleExpander
import com.pirlruc.medsilo.ui.records.guarded
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * Add a schedule to [medicationId] ([scheduleId] null) or correct one in place (CUI-ARCH-001). "Remove" ends the
 * schedule after today with [MedicationData.endSchedule]; there is no hard delete, so logged doses keep their schedule.
 * Writes go to [data], the session's own [MedicationData]; when the vault closes the state becomes Closed for good.
 */
class ScheduleEditViewModel(
    private val medicationId: String,
    scheduleId: String?,
    private val data: MedicationData,
    private val now: () -> Instant = Instant::now,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    newId: () -> String = { UUID.randomUUID().toString() },
) : MedicationScreenModel<ScheduleEditUiState>(ScheduleEditUiState.Loading, ScheduleEditUiState.Closed, data) {
    init {
        val today = today()
        if (scheduleId == null) {
            dispatch(ScheduleEditResult.Loaded(ScheduleForms.blank(newId(), medicationId, today), today))
        } else {
            track { dispatch(ScheduleEditResult.Loaded(load(scheduleId)?.let(ScheduleForms::of), today)) }
        }
    }

    private suspend fun load(id: String): DoseSchedule? = data.observeSchedules(medicationId)
        .map<List<DoseSchedule>, DoseSchedule?> { list -> list.firstOrNull { it.id == id } }
        .catch { emit(null) }
        .first()

    fun onEvent(event: ScheduleEditEvent) {
        val (before, after) = dispatch(event)
        if (before !is ScheduleEditUiState.Editing || after !is ScheduleEditUiState.Editing || before.busy || !after.busy) return
        if (event == ScheduleEditEvent.Save) {
            val schedule = ScheduleForms.schedule(after.form)
            track { dispatch(ScheduleEditResult.WriteDone(guarded { data.saveSchedule(schedule) })) }
        } else {
            val id = after.form.id
            val end = ScheduleForms.removeEnd(after.form, after.today)
            track { dispatch(ScheduleEditResult.WriteDone(guarded { data.endSchedule(id, end) })) }
        }
    }

    private fun today(): Long = ScheduleExpander.localDay(now().toEpochMilli(), zone())

    private fun dispatch(action: ScheduleEditAction) = update { ScheduleEditReducer.reduce(it, action) }
}
