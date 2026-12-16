package com.pirlruc.medsilo.ui.appointments

import com.pirlruc.medsilo.data.AppointmentSaveResult
import com.pirlruc.medsilo.domain.appointment.Appointment
import com.pirlruc.medsilo.domain.appointment.AppointmentDraft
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
        if (before == after) return
        when {
            event == AppointmentEditEvent.Reload && after == AppointmentEditUiState.Loading -> load()
            after is AppointmentEditUiState.CalendarCheck && after.busy -> confirmText(after)
            after is AppointmentEditUiState.Editing && after.busy && (before as? AppointmentEditUiState.Editing)?.busy == false -> save(
                after.form,
            )
        }
    }

    /** The person accepted the new text: the calendar gets it, then the form leaves whatever the answer. */
    private fun confirmText(check: AppointmentEditUiState.CalendarCheck) {
        track {
            guarded { data.calendar.confirmUpdate(check.id, check.warning.hash) }
            dispatch(AppointmentEditResult.CheckDone)
        }
    }

    private fun save(form: AppointmentForm) {
        val draft = AppointmentForms.draft(form)
        track {
            val result = guarded { write(form, draft) }
            val check = if (result is AppointmentSaveResult.Saved && !form.isNew) calendarCheck(result.id) else null
            dispatch(AppointmentEditResult.SaveDone(result, check))
        }
    }

    private suspend fun write(form: AppointmentForm, draft: AppointmentDraft): AppointmentSaveResult =
        if (form.id == null || form.revision == null) data.create(draft) else data.update(form.id, form.revision, draft)

    /**
     * Tells the calendar the appointment was saved: a time-only change goes to the calendar at once. When the shared text
     * changed, the warning with the new text is returned, so the person sees exactly what would leave before it does.
     */
    private suspend fun calendarCheck(id: String): CalendarWarning? {
        val calendar = data.calendar
        if (guarded { calendar.onSaved(id) } != CalendarOutcome.NeedsConfirmation) return null
        val appointment = guarded { data.observe(id).first() } ?: return null
        val setting = calendar.observeSetting().catch { emit(CalendarSettingView()) }.first()
        return CalendarWarnings.of(CalendarWork.UPDATE, appointment, calendar.labels(), setting, secondEvent = false)
    }

    private fun dispatch(action: AppointmentEditAction) = update { AppointmentEditReducer.reduce(it, action) }
}
