package com.pirlruc.medsilo.ui.medication

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.pirlruc.medsilo.ui.records.RecordsRoute
import com.pirlruc.medsilo.ui.reminders.ReminderAccessPort
import com.pirlruc.medsilo.ui.reminders.ReminderSettingsRoute
import com.pirlruc.medsilo.ui.reminders.rememberReminderAccess

/**
 * The medication screens. Their view models live in the session-keyed store the host provides, so none of them
 * outlives a lock or a person switch; each also wipes itself on `onVaultClosed`. Routes carry ids only.
 */
@Composable
internal fun MedicationRouteContent(
    route: RecordsRoute.MedicationRoute,
    data: MedicationData,
    nav: MedicationNav,
    reminders: MedicationReminders,
) {
    when (route) {
        RecordsRoute.Medications -> ListRoute(data, nav)
        is RecordsRoute.MedicationEdit -> EditRoute(data, route.medicationId, nav)
        is RecordsRoute.ScheduleEdit -> ScheduleRoute(data, route, nav.back)
        RecordsRoute.Today -> TodayRoute(data, reminders.access, nav)
        RecordsRoute.ReminderSettings -> ReminderSettingsRoute(reminders.access, reminders.externalUi, nav.back)
        is RecordsRoute.DoseHistory -> HistoryRoute(data, route.medicationId, nav.back)
        is RecordsRoute.Stock -> StockRoute(data, route.medicationId, nav.back)
        is RecordsRoute.AsNeededLog -> AsNeededLogRoute(data, route.medicationId, nav.back)
    }
}

@Composable
private fun ListRoute(data: MedicationData, nav: MedicationNav) {
    val model: MedicationListViewModel = viewModel(factory = viewModelFactory { initializer { MedicationListViewModel(data) } })
    val state by model.state.collectAsStateWithLifecycle()
    val navigation = MedicationListNavigation(
        add = { nav.push(RecordsRoute.MedicationEdit(null)) },
        open = { nav.push(RecordsRoute.MedicationEdit(it)) },
        today = { nav.push(RecordsRoute.Today) },
        back = nav.back,
        reminders = { nav.push(RecordsRoute.ReminderSettings) },
    )
    MedicationListScreen(state, model::retry, navigation)
}

@Composable
private fun EditRoute(data: MedicationData, medicationId: String?, nav: MedicationNav) {
    val model: MedicationEditViewModel =
        viewModel(factory = viewModelFactory { initializer { MedicationEditViewModel(medicationId, data) } })
    val state by model.state.collectAsStateWithLifecycle()
    LaunchedEffect(state) {
        when (val done = state) {
            // A new medicine opens as an existing one, so schedules, stock and history can be added next.
            is MedicationEditUiState.Saved -> if (done.created) nav.replace(RecordsRoute.MedicationEdit(done.id)) else nav.back()
            MedicationEditUiState.Deleted -> nav.back()
            else -> Unit
        }
    }
    val id = (state as? MedicationEditUiState.Editing)?.form?.id ?: medicationId.orEmpty()
    val navigation = MedicationEditNavigation(
        schedule = { nav.push(RecordsRoute.ScheduleEdit(id, it)) },
        stock = { nav.push(RecordsRoute.Stock(id)) },
        history = { nav.push(RecordsRoute.DoseHistory(id)) },
        back = nav.back,
        logDose = { nav.push(RecordsRoute.AsNeededLog(id)) },
    )
    MedicationEditScreen(state, isNew = medicationId == null, onEvent = model::onEvent, navigation = navigation)
}

@Composable
private fun ScheduleRoute(data: MedicationData, route: RecordsRoute.ScheduleEdit, onBack: () -> Unit) {
    val model: ScheduleEditViewModel = viewModel(
        factory = viewModelFactory { initializer { ScheduleEditViewModel(route.medicationId, route.scheduleId, data) } },
    )
    val state by model.state.collectAsStateWithLifecycle()
    LaunchedEffect(state) { if (state == ScheduleEditUiState.Saved) onBack() }
    ScheduleEditScreen(state, isNew = route.scheduleId == null, onEvent = model::onEvent, onBack = onBack)
}

@Composable
private fun TodayRoute(data: MedicationData, access: ReminderAccessPort, nav: MedicationNav) {
    val model: TodayViewModel = viewModel(factory = viewModelFactory { initializer { TodayViewModel(data) } })
    val state by model.state.collectAsStateWithLifecycle()
    val attention = rememberReminderAccess(access).needsAttention
    TodayScreen(
        state,
        model::onEvent,
        nav.back,
        reminderNote = attention,
        onReminders = { nav.push(RecordsRoute.ReminderSettings) },
        onLogDose = { nav.push(RecordsRoute.AsNeededLog(it)) },
    )
}

@Composable
private fun HistoryRoute(data: MedicationData, medicationId: String, onBack: () -> Unit) {
    val model: DoseHistoryViewModel = viewModel(factory = viewModelFactory { initializer { DoseHistoryViewModel(medicationId, data) } })
    val state by model.state.collectAsStateWithLifecycle()
    DoseHistoryScreen(state, model::onEvent, onBack)
}

@Composable
private fun StockRoute(data: MedicationData, medicationId: String, onBack: () -> Unit) {
    val model: StockViewModel = viewModel(factory = viewModelFactory { initializer { StockViewModel(medicationId, data) } })
    val state by model.state.collectAsStateWithLifecycle()
    StockScreen(state, model::onEvent, onBack)
}

@Composable
private fun AsNeededLogRoute(data: MedicationData, medicationId: String, onBack: () -> Unit) {
    val model: AsNeededLogViewModel = viewModel(factory = viewModelFactory { initializer { AsNeededLogViewModel(medicationId, data) } })
    val state by model.state.collectAsStateWithLifecycle()
    LaunchedEffect(state) { if (state == AsNeededLogUiState.Saved) onBack() }
    AsNeededLogScreen(state, model::onEvent, onBack)
}
