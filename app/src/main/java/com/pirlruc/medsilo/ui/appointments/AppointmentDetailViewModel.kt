package com.pirlruc.medsilo.ui.appointments

import com.pirlruc.medsilo.domain.appointment.Appointment
import com.pirlruc.medsilo.domain.appointment.AppointmentBuckets
import com.pirlruc.medsilo.ui.records.guarded
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine

/**
 * One appointment (CUI-ARCH-001): what, when and where, whether it is past (decided again on every clock tick), its
 * visit record, and cancel or delete after a confirmation. [data] is the session's own [AppointmentsData]; when the
 * vault closes the state becomes Closed for good.
 */
class AppointmentDetailViewModel(
    private val appointmentId: String,
    private val data: AppointmentsData,
    private val clock: AppointmentClock,
) : AppointmentScreenModel<AppointmentDetailUiState>(AppointmentDetailUiState.Loading, AppointmentDetailUiState.Closed, data) {
    @Volatile
    private var reader: Job? = null

    init {
        read()
    }

    private fun read() {
        reader?.cancel()
        reader = track {
            combine(data.observe(appointmentId), data.observeRecordOf(appointmentId), clock.ticks()) { appointment, recordId, _ ->
                AppointmentDetailResult.Loaded(appointment?.let { view(it, recordId) })
            }
                .catch<AppointmentDetailResult> { emit(AppointmentDetailResult.LoadFailed) }
                .collect { dispatch(it) }
        }
    }

    private fun view(appointment: Appointment, recordId: String?): AppointmentView {
        val zone = clock.zone()
        val past = AppointmentBuckets.split(listOf(appointment), clock.now(), zone).past.isNotEmpty()
        return AppointmentView(appointment, recordId, past, appointment.time.zone != zone)
    }

    fun onEvent(event: AppointmentDetailEvent) {
        val (before, after) = dispatch(event)
        if (event == AppointmentDetailEvent.Retry && before == AppointmentDetailUiState.Failed) read()
        if (before !is AppointmentDetailUiState.Shown || after !is AppointmentDetailUiState.Shown || before.busy || !after.busy) return
        if (event == AppointmentDetailEvent.ConfirmCancel) {
            val revision = after.view.appointment.revision
            track { dispatch(AppointmentDetailResult.CancelDone(guarded { data.cancel(appointmentId, revision) })) }
        } else {
            track { dispatch(AppointmentDetailResult.DeleteDone(guarded { data.delete(appointmentId) })) }
        }
    }

    private fun dispatch(action: AppointmentDetailAction) = update { AppointmentDetailReducer.reduce(it, action) }
}
