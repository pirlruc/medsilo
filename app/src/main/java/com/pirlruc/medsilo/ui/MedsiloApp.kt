package com.pirlruc.medsilo.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pirlruc.medsilo.AppContainer
import com.pirlruc.medsilo.ui.home.HomeScreen
import com.pirlruc.medsilo.ui.home.HomeViewModel
import com.pirlruc.medsilo.ui.home.Selection
import com.pirlruc.medsilo.ui.home.activePersonName
import com.pirlruc.medsilo.ui.lock.AppLockGate
import com.pirlruc.medsilo.ui.lock.LockViewModel
import com.pirlruc.medsilo.ui.records.RecordsHostAt
import com.pirlruc.medsilo.ui.records.personTitle
import com.pirlruc.medsilo.ui.records.recordsSession
import com.pirlruc.medsilo.ui.reminders.ReminderAccessPort
import com.pirlruc.medsilo.ui.settings.SettingsRoute
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map

@Composable
fun MedsiloApp(container: AppContainer, reminderTaps: Flow<String> = emptyFlow()) {
    val lock: LockViewModel = viewModel(factory = LockViewModel.factory(container))
    LaunchedEffect(lock, reminderTaps) { reminderTaps.collect { lock.offerReminderAlias(it) } }
    // Test tags double as resource ids, so Maestro flows select controls by id (CUI-A11Y-001).
    Box(Modifier.semantics { testTagsAsResourceId = true }) {
        AppLockGate(lock) {
            UnlockedApp(
                lock,
                viewModel(factory = HomeViewModel.factory(container)),
                container.reminders::personFor,
                records = { name, back, today ->
                    OpenPersonRecords(container, name, { active -> lock.setExternalUiActive(active) }, back, today)
                },
                reminders = container.reminderAccess,
            )
        }
    }
}

/**
 * The records of the person whose database is open now. Their name comes from the open session's own person id, never from a
 * list read earlier; [fallbackName] is shown only while the records are locked and there is no session.
 */
@Composable
internal fun OpenPersonRecords(
    container: AppContainer,
    fallbackName: String,
    externalUi: (Boolean) -> Unit,
    onBack: () -> Unit,
    openToday: Boolean,
) {
    val session = container.recordsSession()
    val title = if (session == null) fallbackName else remember(session.key) { container.personTitle(session.personId) }
    RecordsHostAt(session, title, externalUi, onBack, openToday)
}

/** The records section for the person named [personName]; [onBack] returns home. */
internal typealias RecordsSection = @Composable (personName: String, onBack: () -> Unit, openToday: Boolean) -> Unit

/** Resolves a reminder's alias to a person id, off the main thread; null for an unknown alias or a missing key slot. */
internal typealias ReminderRouting = suspend (alias: String) -> String?

@Composable
internal fun UnlockedApp(
    lock: LockViewModel,
    home: HomeViewModel,
    routing: ReminderRouting,
    records: RecordsSection,
    reminders: ReminderAccessPort? = null,
) {
    // Unlock may open another person than before, and this model outlives a lock: read it again at every unlock, before use.
    val unlockedFlow = remember(lock) { lock.state.map { it.unlocked }.distinctUntilChanged() }
    val unlocked by unlockedFlow.collectAsStateWithLifecycle(remember(lock) { lock.state.value.unlocked })
    val readAt = remember(unlocked) {
        home.refresh()
        unlocked
    }
    var screen by rememberSaveable { mutableStateOf(AppScreen.HOME) }
    var openToday by rememberSaveable { mutableStateOf(false) }
    var routed by rememberSaveable { mutableIntStateOf(0) }
    // The registry id the records section was opened for: random, never a name.
    var openedFor by rememberSaveable { mutableStateOf<String?>(null) }
    // A restored records section can meet another person: unlock opens the first one whose records are intact. Their
    // records must not appear under screens the app was showing for someone else, so this starts on home and says who is open.
    // The open vault decides who is open: null (nothing open) is not "another person".
    var openedInstead by remember(readAt) {
        val openId = home.state.value.openId
        mutableStateOf(screen == AppScreen.RECORDS && openId != null && openedFor != openId)
    }
    val shown = if (openedInstead) AppScreen.HOME else screen
    val show = { target: AppScreen ->
        openedInstead = false
        screen = target
    }
    val open = { id: String, today: Boolean ->
        val opened = home.select(id) != Selection.FAILED
        if (opened) {
            openedFor = id
            openToday = today
            // Only a reminder tap asks for today, and each opened tap is counted.
            if (today) routed += 1
        }
        show(if (opened) AppScreen.RECORDS else AppScreen.HOME)
    }
    ReminderTaps(lock, routing) { id -> open(id, true) }
    val state by home.state.collectAsStateWithLifecycle()
    BackHandler(enabled = shown != AppScreen.HOME) { show(AppScreen.HOME) }
    Scaffold(contentWindowInsets = WindowInsets.safeDrawing) { padding ->
        Box(Modifier.padding(padding)) {
            when (shown) {
                AppScreen.HOME ->
                    HomeScreen(
                        state = state,
                        onEvent = home::onEvent,
                        onSelect = { id -> open(id, false) },
                        onSettings = { show(AppScreen.SETTINGS) },
                        openedInstead = openedInstead,
                    )
                AppScreen.RECORDS -> {
                    val name = activePersonName(state)
                    // A new key rebuilds the records section, so a tap while it is open still lands on Today. The person is
                    // part of the key, so a screen stack saved for one person is never restored for another.
                    key(routed, openedFor) { records(name, { show(AppScreen.HOME) }, openToday) }
                }
                AppScreen.SETTINGS -> SettingsRoute(lock = lock, reminders = reminders, onClose = { show(AppScreen.HOME) })
            }
        }
    }
}

/** Opens the person a reminder tap belongs to, through [open]. Content is only composed after unlock. */
@Composable
private fun ReminderTaps(lock: LockViewModel, routing: ReminderRouting, open: (id: String) -> Unit) {
    // takeReminderAlias hands the alias out only while unlocked. The collector is not keyed on the alias: taking it clears
    // the flow, and a key change would cancel the lookup that is still running.
    val latestOpen by rememberUpdatedState(open)
    LaunchedEffect(lock) {
        lock.reminderAlias.filterNotNull().collect {
            val alias = lock.takeReminderAlias() ?: return@collect
            val id = routing(alias) ?: return@collect
            latestOpen(id)
        }
    }
}
