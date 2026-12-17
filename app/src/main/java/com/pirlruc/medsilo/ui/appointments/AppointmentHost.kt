package com.pirlruc.medsilo.ui.appointments

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.pirlruc.medsilo.calendar.CalendarIntents
import com.pirlruc.medsilo.export.ExportWarningText
import com.pirlruc.medsilo.export.ShareSheet
import com.pirlruc.medsilo.ui.UiText
import com.pirlruc.medsilo.ui.records.RecordsRoute
import com.pirlruc.medsilo.ui.records.launchExternal

/**
 * The appointment screens. Their view models live in the session-keyed store the host provides, so none of them
 * outlives a lock or a person switch; each also wipes itself on `onVaultClosed`. Routes carry ids only.
 */
@Composable
internal fun AppointmentRouteContent(
    route: RecordsRoute.AppointmentRoute,
    data: AppointmentsData,
    clock: AppointmentClock,
    nav: AppointmentNav,
    access: CalendarAccessPort? = null,
) {
    when (route) {
        RecordsRoute.Appointments -> ListRoute(data, clock, nav)
        is RecordsRoute.AppointmentDetail -> DetailRoute(data, clock, route.appointmentId, nav)
        is RecordsRoute.AppointmentEdit -> EditRoute(data, clock, route.appointmentId, nav)
        RecordsRoute.CalendarSettings -> SettingsRoute(data, access, nav)
    }
}

@Composable
private fun ListRoute(data: AppointmentsData, clock: AppointmentClock, nav: AppointmentNav) {
    val model: AppointmentListViewModel = viewModel(factory = viewModelFactory { initializer { AppointmentListViewModel(data, clock) } })
    val state by model.state.collectAsStateWithLifecycle()
    val calendarApp = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { nav.externalUi(false) }
    val navigation = AppointmentListNavigation(
        add = { nav.push(RecordsRoute.AppointmentEdit(null)) },
        open = { nav.push(RecordsRoute.AppointmentDetail(it)) },
        back = nav.back,
        settings = { nav.push(RecordsRoute.CalendarSettings) },
    )
    val launch = (state as? AppointmentListUiState.Open)?.leftovers?.launch
    LaunchedEffect(launch) {
        launch ?: return@LaunchedEffect
        var ok = true
        CalendarIntents.send(CalendarIntents.view(launch), nav.externalUi, { calendarApp.launch(it) }) { ok = false }
        model.onEvent(LeftoverEvent.Launched(ok))
    }
    AppointmentListScreen(state, model::onEvent, navigation)
}

@Composable
private fun DetailRoute(data: AppointmentsData, clock: AppointmentClock, appointmentId: String, nav: AppointmentNav) {
    val model: AppointmentDetailViewModel =
        viewModel(factory = viewModelFactory { initializer { AppointmentDetailViewModel(appointmentId, data, clock) } })
    val state by model.state.collectAsStateWithLifecycle()
    LaunchedEffect(state) { if (state == AppointmentDetailUiState.Deleted) nav.back() }
    CalendarLaunches((state as? AppointmentDetailUiState.Shown)?.calendar?.launch, nav.externalUi) {
        model.onEvent(CalendarPanelEvent.Launched(it))
    }
    val navigation = AppointmentDetailNavigation(
        edit = { nav.push(RecordsRoute.AppointmentEdit(appointmentId)) },
        recordVisit = { nav.push(RecordsRoute.Edit(recordId = null, fromAppointment = appointmentId)) },
        openRecord = { nav.push(RecordsRoute.Detail(it)) },
        back = nav.back,
        calendarSettings = { nav.push(RecordsRoute.CalendarSettings) },
    )
    AppointmentDetailScreen(state, model::onEvent, navigation)
}

/**
 * Makes [launch] once: the calendar app's insert or view screen, or the share sheet, through [launchExternal] so the app
 * does not relock while it is open. [launched] is told whether an app took it.
 */
@Composable
private fun CalendarLaunches(launch: CalendarLaunch?, externalUi: (Boolean) -> Unit, launched: (Boolean) -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val words = remember(resources) { ExportWarningText(UiText(resources)) }
    val back = { _: Any? -> externalUi(false) }
    val calendarApp = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult(), back)
    val chooser = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult(), back)
    LaunchedEffect(launch) {
        var ok = true
        when (launch) {
            is CalendarLaunch.HandOff ->
                CalendarIntents.send(CalendarIntents.insert(launch.appointment, launch.text), externalUi, calendarApp::launch) {
                    ok = false
                }
            is CalendarLaunch.Share -> ShareSheet.send(context, launch.export, words.shareTitle(), externalUi, chooser::launch) {
                ok = false
            }
            is CalendarLaunch.ViewEvent -> CalendarIntents.send(CalendarIntents.view(launch.eventId), externalUi, calendarApp::launch) {
                ok = false
            }
            null -> return@LaunchedEffect
        }
        launched(ok)
    }
}

@Composable
private fun EditRoute(data: AppointmentsData, clock: AppointmentClock, appointmentId: String?, nav: AppointmentNav) {
    val model: AppointmentEditViewModel =
        viewModel(factory = viewModelFactory { initializer { AppointmentEditViewModel(appointmentId, data, clock) } })
    val state by model.state.collectAsStateWithLifecycle()
    LaunchedEffect(state) {
        val saved = state as? AppointmentEditUiState.Saved ?: return@LaunchedEffect
        // A new appointment opens as its detail, so Back from there returns to the list.
        if (saved.created) nav.replace(RecordsRoute.AppointmentDetail(saved.id)) else nav.back()
    }
    AppointmentEditScreen(state, isNew = appointmentId == null, onEvent = model::onEvent, onBack = nav.back)
}

@Composable
private fun SettingsRoute(data: AppointmentsData, port: CalendarAccessPort?, nav: AppointmentNav) {
    val context = LocalContext.current
    val access = port ?: remember(context) { SystemCalendarAccess(context.applicationContext) }
    val model: CalendarSettingsViewModel = viewModel(factory = viewModelFactory { initializer { CalendarSettingsViewModel(data, access) } })
    val state by model.state.collectAsStateWithLifecycle()
    // The person may come back from the app's settings with the permission changed.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { model.refresh() }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { answer ->
        nav.externalUi(false)
        model.onEvent(CalendarSettingsEvent.PermissionResult(answer.isNotEmpty() && answer.values.all { it }, access.ask()))
    }
    val screens = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        nav.externalUi(false)
        model.refresh()
    }
    val effect = (state as? CalendarSettingsUiState.Shown)?.effect
    LaunchedEffect(effect) {
        when (effect) {
            SettingsEffect.ASK_PERMISSION -> launchExternal(nav.externalUi, { ask.launch(CalendarPermissions.NAMES) }) {
                model.onEvent(CalendarSettingsEvent.PermissionResult(false, access.ask()))
            }
            SettingsEffect.OPEN_SETTINGS -> launchExternal(nav.externalUi, { screens.launch(CalendarPermissions.appSettings(context)) }) {
                model.refresh()
            }
            SettingsEffect.REVOKE -> CalendarPermissions.revoke(context)
            null -> return@LaunchedEffect
        }
        model.onEvent(CalendarSettingsEvent.EffectDone)
    }
    CalendarSettingsScreen(state, model::onEvent, nav.back)
}
