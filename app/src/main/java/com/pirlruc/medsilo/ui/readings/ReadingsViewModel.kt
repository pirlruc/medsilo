package com.pirlruc.medsilo.ui.readings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pirlruc.medsilo.domain.reading.ReadingKind
import com.pirlruc.medsilo.ui.records.Load
import com.pirlruc.medsilo.ui.records.guarded
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch

/**
 * Glucose, blood pressure and weight readings of the open person (CUI-ARCH-001): the window chart, glucose statistics
 * against the display range, the readings by day, and recent imports with Undo.
 *
 * Health values live in [state] only while the vault is open. [data] is the session's own [ReadingsData]; it is never
 * looked up again. When the vault closes, the state becomes [ReadingsUiState.Closed] for good and late results are
 * ignored. Views are built on [compute], off the main thread.
 */
class ReadingsViewModel(
    private val data: ReadingsData,
    private val now: () -> Instant = Instant::now,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val compute: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    private val _state = MutableStateFlow<ReadingsUiState>(ReadingsUiState.Open())
    val state: StateFlow<ReadingsUiState> = _state.asStateFlow()

    private val jobs = mutableListOf<Job>()

    /** Wipes the screen when the vault closes. Declared after [jobs], before [init]. */
    private val closeHandle: DisposableHandle = data.onVaultClosed(::wipe)

    /** Which window to read; Retry bumps [generation] to read the same one again. */
    private data class Key(val kind: ReadingKind, val days: Int, val generation: Int)

    init {
        jobs += viewModelScope.launch { windows() }
        jobs += viewModelScope.launch {
            data.observeRecentImports().catch { emit(emptyList()) }.collect { dispatch(ReadingsResult.ImportsLoaded(it)) }
        }
    }

    fun onEvent(event: ReadingsEvent) {
        val (before, after) = dispatch(event)
        if (before !is ReadingsUiState.Open || after !is ReadingsUiState.Open) return
        if (!before.busy && after.busy) before.confirm?.let(::change)
        val saving = (after.panel as? ReadingsPanel.Settings)?.form?.takeIf { it.saving }
        if (saving != null && (before.panel as? ReadingsPanel.Settings)?.form?.saving == false) {
            val setting = SettingsForms.setting(saving) ?: return
            viewModelScope.launch { dispatch(ReadingsResult.SettingSaved(guarded { data.saveSetting(setting) })) }
        }
    }

    private fun change(confirm: ReadingsConfirm) {
        viewModelScope.launch {
            when (confirm) {
                is ReadingsConfirm.Delete -> dispatch(ReadingsResult.DeleteDone(guarded { data.delete(confirm.id) }))
                is ReadingsConfirm.Undo -> dispatch(ReadingsResult.UndoDone(guarded { data.deleteBatch(confirm.batchId) }))
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun windows() {
        _state.mapNotNull { (it as? ReadingsUiState.Open)?.let { open -> Key(open.kind, open.days, open.generation) } }
            .distinctUntilChanged()
            .flatMapLatest { key ->
                val bounds = ReadingsViews.bounds(key.days, now(), zone())
                combine(data.observeWindow(key.kind, bounds.fromMs, bounds.toMs), data.observeSetting()) { window, setting ->
                    ReadingsResult.ViewLoaded(key.kind, key.days, Load.Ready(ReadingsViews.of(key.kind, window, setting)), setting)
                }.flowOn(compute).catch { emit(ReadingsResult.ViewLoaded(key.kind, key.days, Load.Failed)) }
            }
            .collect { dispatch(it) }
    }

    /** Runs on the vault dispatcher, so it only swaps references: the state first, then the work. */
    private fun wipe() {
        _state.value = ReadingsUiState.Closed
        jobs.toList().forEach { it.cancel() }
    }

    private fun dispatch(action: ReadingsAction): Pair<ReadingsUiState, ReadingsUiState> {
        while (true) {
            val before = _state.value
            val after = ReadingsReducer.reduce(before, action)
            if (_state.compareAndSet(before, after)) return before to after
        }
    }

    override fun onCleared() {
        closeHandle.dispose()
    }
}
