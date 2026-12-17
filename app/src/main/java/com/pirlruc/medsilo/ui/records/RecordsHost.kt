package com.pirlruc.medsilo.ui.records

import android.content.ActivityNotFoundException
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.data.files.PdfRendererPages
import com.pirlruc.medsilo.domain.appointment.VisitRecord
import com.pirlruc.medsilo.domain.record.MediaType
import com.pirlruc.medsilo.ui.appointments.AppointmentNav
import com.pirlruc.medsilo.ui.appointments.AppointmentRouteContent
import com.pirlruc.medsilo.ui.medication.MedicationNav
import com.pirlruc.medsilo.ui.medication.MedicationReminders
import com.pirlruc.medsilo.ui.medication.MedicationRouteContent
import com.pirlruc.medsilo.ui.records.lab.LabReviewScreen
import com.pirlruc.medsilo.ui.records.lab.LabReviewViewModel
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first

/** MIME types offered by the document picker. The stored type is sniffed from the bytes, not taken from here. */
internal val PICKER_TYPES: Array<String> = MediaType.entries.map { it.mime }.toTypedArray()

private fun newKey(): String = UUID.randomUUID().toString()

private val StackSaver = Saver<List<NavEntry>, ArrayList<String>>(
    save = { RecordsNav.encode(it) },
    restore = { RecordsNav.decode(it, ::newKey) },
)

/**
 * The records section of the active person. [session] is null while the records are locked.
 * [externalUi] is told when the picker or camera covers the app, so leaving for them does not lock it.
 */
@Composable
fun RecordsHost(session: RecordsSession?, personName: String, externalUi: (Boolean) -> Unit, onExit: () -> Unit) {
    RecordsHostAt(session, personName, externalUi, onExit, openToday = false)
}

/** [RecordsHost], opening on Today (the list stays underneath) when [openToday] is set: the target of a reminder tap. */
@Composable
fun RecordsHostAt(session: RecordsSession?, personName: String, externalUi: (Boolean) -> Unit, onExit: () -> Unit, openToday: Boolean) {
    if (session == null) {
        LockedRecords(personName, onExit)
        return
    }
    val stores: RecordsStores = viewModel()
    var stack by rememberSaveable(stateSaver = StackSaver) { mutableStateOf(startStack(openToday)) }
    SideEffect { stores.retain(stack.map { it.key }) }
    BackHandler { if (stack.size > 1) stack = RecordsNav.pop(stack) else onExit() }
    val entry = stack.last()
    val back = { stack = RecordsNav.pop(stack) }
    CompositionLocalProvider(LocalViewModelStoreOwner provides stores.owner(session.key, entry.key)) {
        when (val route = entry.route) {
            RecordsRoute.List -> ListRoute(
                session,
                personName,
                onOpen = { stack = RecordsNav.push(stack, RecordsRoute.Detail(it), newKey()) },
                onAdd = { stack = RecordsNav.push(stack, RecordsRoute.Edit(null), newKey()) },
                onBack = onExit,
                onSection = { stack = RecordsNav.push(stack, it, newKey()) },
            )
            is RecordsRoute.Detail -> DetailRoute(
                session,
                route.recordId,
                externalUi,
                navigate = { stack = RecordsNav.push(stack, it, newKey()) },
                onClosed = { stack = RecordsNav.closeRecord(stack, route.recordId) },
                onBack = back,
            )
            is RecordsRoute.Edit -> EditRoute(
                session,
                route,
                onSaved = { stack = RecordsNav.saved(stack, it, newKey()) },
                onBack = back,
            )
            else -> SectionRoute(
                route,
                session,
                personName,
                externalUi,
                push = { stack = RecordsNav.push(stack, it, newKey()) },
                replace = { stack = RecordsNav.replaceTop(stack, it, newKey()) },
                back = back,
            )
        }
    }
}

/** The routes that do not belong to one record: viewer, lab review, health, medication and appointments. */
@Composable
private fun SectionRoute(
    route: RecordsRoute,
    session: RecordsSession,
    personName: String,
    externalUi: (Boolean) -> Unit,
    push: (RecordsRoute) -> Unit,
    replace: (RecordsRoute) -> Unit,
    back: () -> Unit,
) {
    when (route) {
        is RecordsRoute.Viewer -> ViewerRoute(session, route, back)
        is RecordsRoute.LabReview -> LabReviewRoute(session, route, back)
        is RecordsRoute.HealthRoute -> HealthRouteContent(route, session, personName, externalUi, HealthNav(push = push, back = back))
        is RecordsRoute.MedicationRoute -> MedicationRouteContent(
            route,
            session.medications,
            MedicationNav(push = push, replace = replace, back = back),
            MedicationReminders(session.reminderAccess, externalUi),
        )
        is RecordsRoute.AppointmentRoute -> AppointmentRouteContent(
            route,
            session.appointments,
            session.appointmentClock,
            AppointmentNav(push = push, replace = replace, back = back, externalUi = externalUi),
        )
        RecordsRoute.List, is RecordsRoute.Detail, is RecordsRoute.Edit -> Unit
    }
}

@Composable
private fun LockedRecords(personName: String, onExit: () -> Unit) {
    Column(Modifier.padding(16.dp)) {
        RecordsTopBar(personName, onExit)
        MessageState(stringResource(R.string.records_locked), RecordsTags.ERROR)
    }
}

/** The list; a reminder tap opens on Today with the list underneath so Back lands where it always did. */
private fun startStack(openToday: Boolean): List<NavEntry> {
    val start = RecordsNav.start(newKey())
    return if (openToday) RecordsNav.push(start, RecordsRoute.Today, newKey()) else start
}

@Composable
private fun ListRoute(
    session: RecordsSession,
    personName: String,
    onOpen: (String) -> Unit,
    onAdd: () -> Unit,
    onBack: () -> Unit,
    onSection: (RecordsRoute) -> Unit,
) {
    val model: RecordsListViewModel = viewModel(factory = viewModelFactory { initializer { RecordsListViewModel(session.data) } })
    val state by model.state.collectAsStateWithLifecycle()
    RecordsListScreen(
        personName,
        state,
        model::onEvent,
        onOpen,
        onAdd,
        onBack,
        onSection = onSection,
    )
}

@Composable
private fun DetailRoute(
    session: RecordsSession,
    recordId: String,
    externalUi: (Boolean) -> Unit,
    navigate: (RecordsRoute) -> Unit,
    onClosed: () -> Unit,
    onBack: () -> Unit,
) {
    val model: RecordDetailViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                val loader = ThumbnailLoader(session.data, session.thumbnails, Dispatchers.IO)
                RecordDetailViewModel(recordId, session.data, session.importer, session.capture, loader)
            }
        },
    )
    val state by model.state.collectAsStateWithLifecycle()
    val visitFlow = remember(session, recordId) { session.appointments.observeVisitOf(recordId).catch { emit(null) } }
    val visit by visitFlow.collectAsStateWithLifecycle(null)
    LaunchedEffect(state.closed) { if (state.closed) onClosed() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        externalUi(false)
        model.onEvent(RecordDetailEvent.Picked(uri))
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
        externalUi(false)
        model.onEvent(RecordDetailEvent.Captured(saved))
    }
    RecordDetailScreen(
        state = state,
        onEvent = model::onEvent,
        onEdit = { navigate(RecordsRoute.Edit(recordId)) },
        onOpenFile = { navigate(RecordsRoute.Viewer(recordId, it)) },
        onPickFile = { launchExternal(externalUi, { picker.launch(PICKER_TYPES) }) { model.onEvent(RecordDetailEvent.Picked(null)) } },
        onTakePhoto = {
            model.prepareCapture()?.let { uri ->
                launchExternal(externalUi, { camera.launch(uri) }) { model.onEvent(RecordDetailEvent.CameraFailed) }
            }
        },
        onLab = { navigate(RecordsRoute.LabReview(recordId, it)) },
        onBack = onBack,
        onTrend = { navigate(RecordsRoute.TrendDetail(it)) },
        visit = visit?.let { appointment -> VisitLink(appointment.time.date) { navigate(RecordsRoute.AppointmentDetail(appointment.id)) } },
    )
}

/** Marks external UI active around [launch]; [failed] runs when no activity can handle it. */
internal fun launchExternal(externalUi: (Boolean) -> Unit, launch: () -> Unit, failed: () -> Unit) {
    externalUi(true)
    try {
        launch()
    } catch (_: ActivityNotFoundException) {
        externalUi(false)
        failed()
    }
}

@Composable
private fun EditRoute(session: RecordsSession, route: RecordsRoute.Edit, onSaved: (String) -> Unit, onBack: () -> Unit) {
    val recordId = route.recordId
    val fallbackTitle = stringResource(R.string.appt_visit_title)
    val model: RecordEditViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                val visit = route.fromAppointment?.let { id ->
                    VisitPrefill(id) { session.appointments.observe(id).first()?.let { VisitRecord.draftFor(it, fallbackTitle) } }
                }
                RecordEditViewModel(recordId, session.data, visit = visit)
            }
        },
    )
    val state by model.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.savedId) { state.savedId?.let(onSaved) }
    RecordEditScreen(state, isNew = recordId == null, onEvent = model::onEvent, onBack = onBack)
}

@Composable
private fun ViewerRoute(session: RecordsSession, route: RecordsRoute.Viewer, onBack: () -> Unit) {
    val width = LocalWindowInfo.current.containerSize.width
    val model: AttachmentViewerViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                val pdf = Dispatchers.IO.limitedParallelism(1)
                AttachmentViewerViewModel(
                    route.recordId,
                    route.attachmentId,
                    session.data,
                    Dispatchers.IO,
                    { PdfRendererPages.open(it, pdf) },
                    width,
                )
            }
        },
    )
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { model.onEvent(AttachmentViewerEvent.Stop) }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { model.onEvent(AttachmentViewerEvent.Start) }
    val state by model.state.collectAsStateWithLifecycle()
    AttachmentViewerScreen(state, model::onEvent, onBack)
}

@Composable
private fun LabReviewRoute(session: RecordsSession, route: RecordsRoute.LabReview, onBack: () -> Unit) {
    val model: LabReviewViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                LabReviewViewModel(route.recordId, route.attachmentId, session.data) { info, onPage -> session.scanner.scan(info, onPage) }
            }
        },
    )
    val state by model.state.collectAsStateWithLifecycle()
    LabReviewScreen(state, editing = route.attachmentId == null, onEvent = model::onEvent, onDone = onBack)
}
