package com.pirlruc.medsilo.ui.records

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.pirlruc.medsilo.domain.reading.ReadingKind
import com.pirlruc.medsilo.ui.health.openPrivacyPolicy
import com.pirlruc.medsilo.ui.imports.ImportActions
import com.pirlruc.medsilo.ui.imports.ImportDispatchers
import com.pirlruc.medsilo.ui.imports.ImportOrigin
import com.pirlruc.medsilo.ui.imports.ImportScreen
import com.pirlruc.medsilo.ui.imports.ImportViewModel
import com.pirlruc.medsilo.ui.readings.ReadingEditScreen
import com.pirlruc.medsilo.ui.readings.ReadingEditUiState
import com.pirlruc.medsilo.ui.readings.ReadingEditViewModel
import com.pirlruc.medsilo.ui.readings.ReadingsNavigation
import com.pirlruc.medsilo.ui.readings.ReadingsScreen
import com.pirlruc.medsilo.ui.readings.ReadingsViewModel
import com.pirlruc.medsilo.ui.trends.TrendDetailScreen
import com.pirlruc.medsilo.ui.trends.TrendDetailViewModel
import com.pirlruc.medsilo.ui.trends.TrendsScreen
import com.pirlruc.medsilo.ui.trends.TrendsViewModel
import kotlinx.coroutines.Dispatchers

/** MIME types offered by the CSV picker; many providers label a CSV as plain text or as a spreadsheet. */
internal val CSV_TYPES: Array<String> = arrayOf("text/csv", "text/comma-separated-values", "text/plain", "application/vnd.ms-excel")

/** What a trends, readings or import screen can do to the host's back stack. */
internal class HealthNav(val push: (RecordsRoute) -> Unit, val back: () -> Unit)

/**
 * The trends, readings and import screens. Their view models live in the session-keyed store the host provides, so
 * none of them outlives a lock or a person switch; each also wipes itself on `onVaultClosed`.
 */
@Composable
internal fun HealthRouteContent(
    route: RecordsRoute.HealthRoute,
    session: RecordsSession,
    personName: String,
    externalUi: (Boolean) -> Unit,
    nav: HealthNav,
) {
    when (route) {
        RecordsRoute.Trends -> TrendsRoute(session, nav)
        is RecordsRoute.TrendDetail -> TrendDetailRoute(session, route.analyteId, nav.back)
        RecordsRoute.Readings -> ReadingsRoute(session, nav)
        is RecordsRoute.ReadingEdit -> ReadingEditRoute(session, route, nav.back)
        is RecordsRoute.Import -> ImportRoute(session, route.origin, personName, externalUi, nav.back)
    }
}

@Composable
private fun TrendsRoute(session: RecordsSession, nav: HealthNav) {
    val model: TrendsViewModel = viewModel(factory = viewModelFactory { initializer { TrendsViewModel(session.data) } })
    val state by model.state.collectAsStateWithLifecycle()
    TrendsScreen(state, model::onEvent, onOpen = { nav.push(RecordsRoute.TrendDetail(it)) }, onBack = nav.back)
}

@Composable
private fun TrendDetailRoute(session: RecordsSession, analyteId: String, onBack: () -> Unit) {
    val model: TrendDetailViewModel =
        viewModel(factory = viewModelFactory { initializer { TrendDetailViewModel(analyteId, session.data) } })
    val state by model.state.collectAsStateWithLifecycle()
    TrendDetailScreen(state, model::onEvent, onBack)
}

@Composable
private fun ReadingsRoute(session: RecordsSession, nav: HealthNav) {
    val model: ReadingsViewModel = viewModel(factory = viewModelFactory { initializer { ReadingsViewModel(session.readings) } })
    val state by model.state.collectAsStateWithLifecycle()
    val navigation = ReadingsNavigation(
        add = { nav.push(RecordsRoute.ReadingEdit(it, null)) },
        edit = { kind, id -> nav.push(RecordsRoute.ReadingEdit(kind, id)) },
        importFile = { nav.push(RecordsRoute.Import(ImportOrigin.FILE)) },
        importHealth = { nav.push(RecordsRoute.Import(ImportOrigin.HEALTH_CONNECT)) },
        back = nav.back,
    )
    ReadingsScreen(state, model::onEvent, navigation)
}

@Composable
private fun ReadingEditRoute(session: RecordsSession, route: RecordsRoute.ReadingEdit, onBack: () -> Unit) {
    val model: ReadingEditViewModel = viewModel(
        factory = viewModelFactory { initializer { ReadingEditViewModel(route.kind, route.readingId, session.readings) } },
    )
    val state by model.state.collectAsStateWithLifecycle()
    LaunchedEffect(state) { if (state == ReadingEditUiState.Saved) onBack() }
    ReadingEditScreen(state, route.kind, editing = route.readingId != null, onEvent = model::onEvent, onBack = onBack)
}

@Composable
private fun ImportRoute(
    session: RecordsSession,
    origin: ImportOrigin,
    personName: String,
    externalUi: (Boolean) -> Unit,
    onBack: () -> Unit,
) {
    val model: ImportViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                ImportViewModel(
                    origin,
                    session.readings,
                    session.csvFiles,
                    session.health,
                    ImportDispatchers(Dispatchers.IO, Dispatchers.Default),
                )
            }
        },
    )
    val state by model.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        externalUi(false)
        model.onPicked(uri)
    }
    var asking by rememberSaveable { mutableStateOf<ReadingKind?>(null) }
    val contract = remember(session.health) { session.health.requestContract() }
    val permission = rememberLauncherForActivityResult(contract) { granted ->
        externalUi(false)
        asking?.let { model.onPermission(it, granted) }
        asking = null
    }
    val actions = ImportActions(
        pick = { launchExternal(externalUi, { picker.launch(CSV_TYPES) }) { model.onPicked(null) } },
        allow = { kind ->
            asking = kind
            // Exactly one permission per tap (D9): the view model builds the set from the kind.
            launchExternal(externalUi, { permission.launch(model.permissionsFor(kind)) }) { model.onPermission(kind, emptySet()) }
        },
        openPolicy = { openPrivacyPolicy(context) },
        back = onBack,
    )
    ImportScreen(state, personName, model::onEvent, actions)
}
