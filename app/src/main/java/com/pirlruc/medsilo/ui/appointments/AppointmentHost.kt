package com.pirlruc.medsilo.ui.appointments

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.pirlruc.medsilo.ui.records.RecordsRoute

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
) {
    when (route) {
        RecordsRoute.Appointments -> ListRoute(data, clock, nav)
        is RecordsRoute.AppointmentDetail -> DetailRoute(data, clock, route.appointmentId, nav)
        is RecordsRoute.AppointmentEdit -> EditRoute(data, clock, route.appointmentId, nav)
        // The calendar settings arrive with MS-050-T2b. Nothing pushes this route yet; a restored one leaves at once.
        RecordsRoute.CalendarSettings -> LaunchedEffect(route) { nav.back() }
    }
}

@Composable
private fun ListRoute(data: AppointmentsData, clock: AppointmentClock, nav: AppointmentNav) {
    val model: AppointmentListViewModel = viewModel(factory = viewModelFactory { initializer { AppointmentListViewModel(data, clock) } })
    val state by model.state.collectAsStateWithLifecycle()
    val navigation = AppointmentListNavigation(
        add = { nav.push(RecordsRoute.AppointmentEdit(null)) },
        open = { nav.push(RecordsRoute.AppointmentDetail(it)) },
        back = nav.back,
    )
    AppointmentListScreen(state, model::onEvent, navigation)
}

@Composable
private fun DetailRoute(data: AppointmentsData, clock: AppointmentClock, appointmentId: String, nav: AppointmentNav) {
    val model: AppointmentDetailViewModel =
        viewModel(factory = viewModelFactory { initializer { AppointmentDetailViewModel(appointmentId, data, clock) } })
    val state by model.state.collectAsStateWithLifecycle()
    LaunchedEffect(state) { if (state == AppointmentDetailUiState.Deleted) nav.back() }
    val navigation = AppointmentDetailNavigation(
        edit = { nav.push(RecordsRoute.AppointmentEdit(appointmentId)) },
        recordVisit = { nav.push(RecordsRoute.Edit(recordId = null, fromAppointment = appointmentId)) },
        openRecord = { nav.push(RecordsRoute.Detail(it)) },
        back = nav.back,
    )
    AppointmentDetailScreen(state, model::onEvent, navigation)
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
