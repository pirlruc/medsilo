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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pirlruc.medsilo.AppContainer
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.domain.person.PersonRegistry
import com.pirlruc.medsilo.ui.home.HomeScreen
import com.pirlruc.medsilo.ui.home.HomeViewModel
import com.pirlruc.medsilo.ui.home.Selection
import com.pirlruc.medsilo.ui.lock.AppLockGate
import com.pirlruc.medsilo.ui.lock.LockViewModel
import com.pirlruc.medsilo.ui.records.RecordsHostAt
import com.pirlruc.medsilo.ui.records.recordsSession
import com.pirlruc.medsilo.ui.reminders.ReminderAccessPort
import com.pirlruc.medsilo.ui.settings.SettingsRoute
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull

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
                    RecordsHostAt(container.recordsSession(), name, { active -> lock.setExternalUiActive(active) }, back, today)
                },
                reminders = container.reminderAccess,
            )
        }
    }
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
    var screen by rememberSaveable { mutableStateOf(AppScreen.HOME) }
    var openToday by rememberSaveable { mutableStateOf(false) }
    var routed by rememberSaveable { mutableIntStateOf(0) }
    // Content is only composed after unlock, and takeReminderAlias hands the alias out only while unlocked. The collector is
    // not keyed on the alias: taking it clears the flow, and a key change would cancel the lookup that is still running.
    LaunchedEffect(lock) {
        lock.reminderAlias.filterNotNull().collect {
            val alias = lock.takeReminderAlias() ?: return@collect
            val id = routing(alias) ?: return@collect
            if (home.select(id) != Selection.FAILED) {
                openToday = true
                routed += 1
                screen = AppScreen.RECORDS
            }
        }
    }
    val state by home.state.collectAsStateWithLifecycle()
    BackHandler(enabled = screen != AppScreen.HOME) { screen = AppScreen.HOME }
    Scaffold(contentWindowInsets = WindowInsets.safeDrawing) { padding ->
        Box(Modifier.padding(padding)) {
            when (screen) {
                AppScreen.HOME ->
                    HomeScreen(
                        state = state,
                        onEvent = home::onEvent,
                        onSelect = { id ->
                            if (home.select(id) != Selection.FAILED) {
                                openToday = false
                                screen = AppScreen.RECORDS
                            }
                        },
                        onSettings = { screen = AppScreen.SETTINGS },
                    )
                AppScreen.RECORDS -> {
                    val active = state.people.firstOrNull { it.id == state.activeId }
                    val name = if (active == null ||
                        active.id == PersonRegistry.DEFAULT_ID
                    ) {
                        stringResource(R.string.person_me)
                    } else {
                        active.label
                    }
                    // A new key rebuilds the records section, so a tap while it is open still lands on Today.
                    key(routed) { records(name, { screen = AppScreen.HOME }, openToday) }
                }
                AppScreen.SETTINGS -> SettingsRoute(lock = lock, reminders = reminders, onClose = { screen = AppScreen.HOME })
            }
        }
    }
}
