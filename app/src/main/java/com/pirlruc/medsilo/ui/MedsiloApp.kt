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
import com.pirlruc.medsilo.ui.records.RecordsScreen
import com.pirlruc.medsilo.ui.settings.SettingsRoute

@Composable
fun MedsiloApp(container: AppContainer) {
    val lock: LockViewModel = viewModel(factory = LockViewModel.factory(container))
    AppLockGate(lock) {
        UnlockedApp(lock, viewModel(factory = HomeViewModel.factory(container)))
    }
}

@Composable
internal fun UnlockedApp(lock: LockViewModel, home: HomeViewModel) {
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
                        onSelect = { id ->
                            when (home.select(id)) {
                                Selection.OPEN -> screen = AppScreen.RECORDS
                                Selection.SWITCHED -> {
                                    lock.lockForPersonSwitch()
                                    screen = AppScreen.RECORDS
                                }
                                Selection.FAILED -> Unit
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
                    RecordsScreen(personName = name, onBack = { screen = AppScreen.HOME })
                }
                AppScreen.SETTINGS -> SettingsRoute(lock = lock, onClose = { screen = AppScreen.HOME })
            }
        }
    }
}
