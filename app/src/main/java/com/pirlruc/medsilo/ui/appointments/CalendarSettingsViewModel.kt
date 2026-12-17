package com.pirlruc.medsilo.ui.appointments

import com.pirlruc.medsilo.domain.appointment.PermissionAsk
import com.pirlruc.medsilo.ui.records.guarded
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.catch

/**
 * The calendar settings of the open person (CUI-ARCH-001): "Keep calendar events up to date", the manageable-calendar
 * picker, and Remove all. The permission is app-wide and read from [access]; the setting is this person's, through the
 * session's [AppointmentsData]. The calendars are listed only while the setting is on and the permission is granted, so
 * nothing reads the calendar provider before then. When the vault closes the state becomes Closed for good.
 */
class CalendarSettingsViewModel(private val data: AppointmentsData, private val access: CalendarAccessPort) :
    AppointmentScreenModel<CalendarSettingsUiState>(CalendarSettingsUiState.Loading, CalendarSettingsUiState.Closed, data) {
    private val calendar = data.calendar

    @Volatile
    private var reader: Job? = null

    init {
        read()
    }

    private fun read() {
        reader?.cancel()
        reader = track {
            calendar.observeSetting().catch { emit(CalendarSettingView()) }.collect { setting ->
                val ask = access.ask()
                dispatch(CalendarSettingsResult.Loaded(setting, ask, access.sdk))
                if (setting.directEnabled && ask == PermissionAsk.ON) listCalendars()
            }
        }
    }

    private suspend fun listCalendars() {
        val available = guarded { calendar.providerAvailable() } == true
        val calendars = if (available) guarded { calendar.ownedCalendars() }.orEmpty() else emptyList()
        dispatch(CalendarSettingsResult.Calendars(available, calendars))
    }

    /** Reads the permission again (the person may come back from the app's settings) and lists the calendars again. */
    fun refresh() {
        read()
    }

    fun onEvent(event: CalendarSettingsEvent) {
        val before = state.value as? CalendarSettingsUiState.Shown
        val action = if (event is CalendarSettingsEvent.PermissionResult) answered(event.granted) else event
        val (_, after) = dispatch(action)
        val shown = after as? CalendarSettingsUiState.Shown ?: return
        if (before == null || before.busy == shown.busy) return
        when (shown.busy) {
            SettingsBusy.SAVING -> save(action)
            SettingsBusy.REMOVING -> track { dispatch(CalendarSettingsResult.RemovedAll(guarded { calendar.removeAll() })) }
            else -> Unit
        }
    }

    /** Records a refusal before the reducer reads the row's new state. */
    private fun answered(granted: Boolean): CalendarSettingsEvent.PermissionResult {
        if (!granted) access.markDenied()
        return CalendarSettingsEvent.PermissionResult(granted, access.ask())
    }

    private fun save(event: CalendarSettingsEvent) {
        track {
            val outcome = guarded {
                when (event) {
                    is CalendarSettingsEvent.Pick -> calendar.chooseCalendar(event.calendarId)
                    is CalendarSettingsEvent.Toggle -> calendar.setDirectEnabled(event.on)
                    else -> calendar.setDirectEnabled(true)
                }
            }
            val turnedOff = event is CalendarSettingsEvent.Toggle && !event.on
            dispatch(CalendarSettingsResult.WriteDone(outcome == CalendarOutcome.Done, turnedOff))
            // A write that changes nothing in the setting does not make the reader emit again.
            if (outcome == CalendarOutcome.Done && !turnedOff) read()
        }
    }

    private fun dispatch(action: CalendarSettingsAction) = update { CalendarSettingsReducer.reduce(it, action) }
}
