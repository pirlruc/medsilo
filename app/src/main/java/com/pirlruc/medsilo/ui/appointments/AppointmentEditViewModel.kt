package com.pirlruc.medsilo.ui.appointments

import com.pirlruc.medsilo.domain.appointment.Appointment
import com.pirlruc.medsilo.ui.records.guarded
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first

/**
 * Add an appointment ([appointmentId] null) or edit one (CUI-ARCH-001). The draft lives in [state] only: never in
 * `SavedStateHandle`, `rememberSaveable` or the route. An update names the revision it loaded; "Changed elsewhere"
 * offers a reload. Writes go to [data], the session's own [AppointmentsData]; when the vault closes the state becomes
 * Closed for good.
 */
class AppointmentEditViewModel(
    private val appointmentId: String?,
    private val data: AppointmentsData,
    private val clock: AppointmentClock,
) : AppointmentScreenModel<AppointmentEditUiState>(AppointmentEditUiState.Loading, AppointmentEditUiState.Closed, data) {
    @Volatile
    private var loader: Job? = null

    init {
        load()
    }

    /** One job, form first: the reducer ignores direct mode while Loading. A reload replaces the earlier job. */
    private fun load() {
        loader?.cancel()
        loader = track {
            val zone = clock.zone()
            val form = if (appointmentId ==
                null
            ) {
                AppointmentForms.blank(clock.now().atZone(zone).toLocalDate(), zone)
            } else {
                read(appointmentId)
            }
            dispatch(AppointmentEditResult.Loaded(form, zone.id))
            if (form != null) {
                data.observeDirectMode().catch { emit(false) }.collect { dispatch(AppointmentEditResult.DirectMode(it)) }
            }
        }
    }

    private suspend fun read(id: String): AppointmentForm? =
        data.observe(id).catch<Appointment?> { emit(null) }.first()?.let(AppointmentForms::of)

    fun onEvent(event: AppointmentEditEvent) {
        val (before, after) = dispatch(event)
        if (event == AppointmentEditEvent.Reload && after == AppointmentEditUiState.Loading && before != after) {
            load()
            return
        }
        if (before !is AppointmentEditUiState.Editing || after !is AppointmentEditUiState.Editing || before.busy || !after.busy) return
        val form = after.form
        val draft = AppointmentForms.draft(form)
        track {
            val result = guarded {
                if (form.id == null || form.revision == null) data.create(draft) else data.update(form.id, form.revision, draft)
            }
            dispatch(AppointmentEditResult.SaveDone(result))
        }
    }

    private fun dispatch(action: AppointmentEditAction) = update { AppointmentEditReducer.reduce(it, action) }
}
