package com.pirlruc.medsilo.ui.appointments

import com.pirlruc.medsilo.data.AppointmentSaveResult
import com.pirlruc.medsilo.domain.appointment.Appointment
import com.pirlruc.medsilo.domain.appointment.AppointmentBuckets
import com.pirlruc.medsilo.domain.appointment.CalendarSection
import com.pirlruc.medsilo.ui.records.guarded
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine

/**
 * One appointment (CUI-ARCH-001): what, when and where, whether it is past (decided again on every clock tick), its
 * visit record, its calendar section, and cancel or delete after a confirmation. Every calendar action that sends text
 * shows the warning first and passes the hash of exactly that text to the writer. [data] is the session's own
 * [AppointmentsData]; when the vault closes the state becomes Closed for good.
 */
class AppointmentDetailViewModel(
    private val appointmentId: String,
    private val data: AppointmentsData,
    private val clock: AppointmentClock,
) : AppointmentScreenModel<AppointmentDetailUiState>(AppointmentDetailUiState.Loading, AppointmentDetailUiState.Closed, data) {
    private val calendar = data.calendar

    @Volatile
    private var reader: Job? = null

    init {
        read()
        // Finishes pending calendar work once per opening; outside direct mode it makes no provider call.
        track { guarded { calendar.reconcile(appointmentId) } }
    }

    private fun read() {
        reader?.cancel()
        reader = track {
            combine(data.observe(appointmentId), data.observeRecordOf(appointmentId), clock.ticks(), panelFacts()) {
                    appointment,
                    recordId,
                    _,
                    panel,
                ->
                val loaded: Pair<AppointmentDetailResult, CalendarPanelResult?> =
                    AppointmentDetailResult.Loaded(appointment?.let { view(it, recordId) }) to panel
                loaded
            }
                .catch { emit(AppointmentDetailResult.LoadFailed to null) }
                .collect { (result, panel) ->
                    dispatch(result)
                    panel?.let(::dispatch)
                }
        }
    }

    /** The section, direct mode and the setting; a calendar read that fails shows the plain "Not in a calendar". */
    private fun panelFacts(): Flow<CalendarPanelResult.Loaded> =
        combine(calendar.observeSection(appointmentId), data.observeDirectMode(), calendar.observeSetting()) { section, direct, setting ->
            CalendarPanelResult.Loaded(section, direct, setting)
        }.catch { emit(CalendarPanelResult.Loaded(CalendarSection(CalendarSection.Kind.NOT_ADDED), false, CalendarSettingView())) }

    private fun view(appointment: Appointment, recordId: String?): AppointmentView {
        val zone = clock.zone()
        val past = AppointmentBuckets.split(listOf(appointment), clock.now(), zone).past.isNotEmpty()
        return AppointmentView(appointment, recordId, past, appointment.time.zone != zone)
    }

    fun onEvent(event: AppointmentDetailEvent) {
        if (event is CalendarPanelEvent) {
            onCalendar(event)
            return
        }
        val (before, after) = dispatch(event)
        if (event == AppointmentDetailEvent.Retry && before == AppointmentDetailUiState.Failed) read()
        if (before !is AppointmentDetailUiState.Shown || after !is AppointmentDetailUiState.Shown || before.busy || !after.busy) return
        confirmed(event, after)
    }

    /** Runs the confirmed cancel or delete; the reducer has already set busy. */
    private fun confirmed(event: AppointmentDetailEvent, state: AppointmentDetailUiState.Shown) {
        when (event) {
            AppointmentDetailEvent.ConfirmCancel -> cancel(state)
            AppointmentDetailEvent.ConfirmDeleteAnyway ->
                track { dispatch(AppointmentDetailResult.DeleteDone(guarded { data.deleteAnyway(appointmentId) })) }
            else -> track { dispatch(AppointmentDetailResult.DeleteDone(guarded { data.delete(appointmentId) })) }
        }
    }

    /** Cancels, then removes MedSilo's event when the box was left checked and the calendar can be reached. */
    private fun cancel(state: AppointmentDetailUiState.Shown) {
        val revision = state.view.appointment.revision
        val remove = state.removeOnCancel && state.calendar.managed
        track {
            val result = guarded { data.cancel(appointmentId, revision) }
            dispatch(AppointmentDetailResult.CancelDone(result))
            if (remove && result is AppointmentSaveResult.Saved) {
                dispatch(CalendarPanelResult.Started(CalendarWork.REMOVE))
                dispatch(CalendarPanelResult.Done(CalendarWork.REMOVE, guarded { calendar.remove(appointmentId) }))
            }
        }
    }

    private fun onCalendar(event: CalendarPanelEvent) {
        val shown = state.value as? AppointmentDetailUiState.Shown ?: return
        val panel = shown.calendar
        when (event) {
            is CalendarPanelEvent.Ask -> ask(shown, event.work)
            CalendarPanelEvent.Continue -> panel.warning?.let { warning ->
                val (_, after) = dispatch(event)
                if ((after as? AppointmentDetailUiState.Shown)?.calendar?.working == warning.work) start(shown.view.appointment, warning)
            }
            is CalendarPanelEvent.Launched -> {
                val launch = panel.launch
                dispatch(event)
                if (event.ok && launch is CalendarLaunch.HandOff) {
                    track {
                        dispatch(
                            CalendarPanelResult.Done(
                                CalendarWork.HAND_OFF,
                                guarded {
                                    calendar.markHandedOff(appointmentId, launch.text.hash())
                                },
                            ),
                        )
                    }
                }
            }
            else -> dispatch(event)
        }
    }

    private fun ask(shown: AppointmentDetailUiState.Shown, work: CalendarWork) {
        val panel = shown.calendar
        if (panel.working != null || panel.warning != null) return
        when (work) {
            CalendarWork.REMOVE -> startNow(work) { calendar.remove(appointmentId) }
            CalendarWork.TRY_AGAIN -> startNow(work) { calendar.tryAgain(appointmentId) }
            CalendarWork.OPEN_EVENT -> panel.section?.eventId?.let { eventId ->
                dispatch(CalendarPanelResult.Started(work))
                dispatch(CalendarPanelResult.Launch(CalendarLaunch.ViewEvent(eventId)))
            }
            else -> {
                val gone = panel.section?.kind == CalendarSection.Kind.GONE
                val warning = CalendarWarnings.of(work, shown.view.appointment, calendar.labels(), panel.setting, panel.handedOff, gone)
                dispatch(CalendarPanelResult.ShowWarning(warning))
            }
        }
    }

    /** Runs [work], which sends no text, without a warning. */
    private fun startNow(work: CalendarWork, call: suspend () -> CalendarOutcome) {
        dispatch(CalendarPanelResult.Started(work))
        track { dispatch(CalendarPanelResult.Done(work, guarded { call() })) }
    }

    /** Runs [warning]'s action with the hash of the text the person just read. */
    private fun start(appointment: Appointment, warning: CalendarWarning) {
        val hash = warning.hash
        when (warning.work) {
            CalendarWork.HAND_OFF -> dispatch(CalendarPanelResult.Launch(CalendarLaunch.HandOff(appointment, warning.text)))
            CalendarWork.SHARE -> track {
                dispatch(
                    when (val result = guarded { calendar.exportIcs(appointmentId, hash) }) {
                        is ShareResult.Made -> CalendarPanelResult.Launch(CalendarLaunch.Share(result.export))
                        ShareResult.TextChanged -> CalendarPanelResult.Done(CalendarWork.SHARE, CalendarOutcome.NeedsConfirmation)
                        else -> CalendarPanelResult.Done(CalendarWork.SHARE, null)
                    },
                )
            }
            else -> track { dispatch(CalendarPanelResult.Done(warning.work, guarded { write(warning.work, hash) })) }
        }
    }

    private suspend fun write(work: CalendarWork, hash: String): CalendarOutcome = when (work) {
        CalendarWork.UPDATE -> calendar.confirmUpdate(appointmentId, hash)
        CalendarWork.CONFIRM_PENDING -> calendar.confirmPending(appointmentId, hash)
        else -> calendar.add(appointmentId, hash)
    }

    private fun dispatch(action: AppointmentDetailAction) = update { AppointmentDetailReducer.reduce(it, action) }
}
