package com.pirlruc.medsilo.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import com.pirlruc.medsilo.ui.records.RecordsHost
import com.pirlruc.medsilo.ui.records.recordsSession
import com.pirlruc.medsilo.ui.settings.SettingsRoute

@Composable
fun MedsiloApp(container: AppContainer) {
    val lock: LockViewModel = viewModel(factory = LockViewModel.factory(container))
    // Test tags double as resource ids, so Maestro flows select controls by id (CUI-A11Y-001).
    Box(Modifier.semantics { testTagsAsResourceId = true }) {
        AppLockGate(lock) {
            UnlockedApp(lock, viewModel(factory = HomeViewModel.factory(container))) { name, back ->
                RecordsHost(container.recordsSession(), name, { active -> lock.setExternalUiActive(active) }, back)
            }
        }
    }
}

/** The records section for the person named [personName]; [onBack] returns home. */
internal typealias RecordsSection = @Composable (personName: String, onBack: () -> Unit) -> Unit

@Composable
internal fun UnlockedApp(lock: LockViewModel, home: HomeViewModel, records: RecordsSection) {
    var screen by rememberSaveable { mutableStateOf(AppScreen.HOME) }
    val state by home.state.collectAsStateWithLifecycle()
    BackHandler(enabled = screen != AppScreen.HOME) { screen = AppScreen.HOME }
    Scaffold(contentWindowInsets = WindowInsets.safeDrawing) { padding ->
        Box(Modifier.padding(padding)) {
            when (screen) {
                AppScreen.HOME ->
                    HomeScreen(
                        state = state,
                        onEvent = home::onEvent,
                        onSelect = { id -> if (home.select(id) != Selection.FAILED) screen = AppScreen.RECORDS },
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
                    records(name) { screen = AppScreen.HOME }
                }
                AppScreen.SETTINGS -> SettingsRoute(lock = lock, onClose = { screen = AppScreen.HOME })
            }
        }
    }
}
