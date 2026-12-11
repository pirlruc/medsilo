package com.pirlruc.medsilo.ui.readings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pirlruc.medsilo.data.GlucoseSetting
import com.pirlruc.medsilo.domain.reading.Reading
import com.pirlruc.medsilo.domain.reading.ReadingKind
import com.pirlruc.medsilo.ui.records.guarded
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Add a reading of [kind] by hand ([readingId] null) or edit a manual one (CUI-ARCH-001). The draft lives in [state]
 * only: never in `SavedStateHandle` or the route. The save goes to [data], the session's own [ReadingsData]. When the
 * vault closes the state becomes [ReadingEditUiState.Closed] for good and a late result is ignored.
 */
class ReadingEditViewModel(
    private val kind: ReadingKind,
    private val readingId: String?,
    private val data: ReadingsData,
    private val now: () -> Instant = Instant::now,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) : ViewModel() {
    private val _state = MutableStateFlow<ReadingEditUiState>(ReadingEditUiState.Loading)
    val state: StateFlow<ReadingEditUiState> = _state.asStateFlow()

    @Volatile
    private var job: Job? = null

    /** Wipes the draft when the vault closes. Declared before [init]. */
    private val closeHandle: DisposableHandle = data.onVaultClosed(::wipe)

    init {
        job = viewModelScope.launch { dispatch(ReadingEditResult.Loaded(start())) }
    }

    private suspend fun start(): ReadingForm? {
        if (readingId == null) {
            val setting = data.observeSetting().catch { emit(GlucoseSetting.DEFAULT) }.first()
            return ReadingForms.blank(kind, clock(), setting)
        }
        val reading = data.observeReading(readingId).map<Reading?, Reading?> { it }.catch { emit(null) }.first()
        return reading?.let { ReadingForms.of(it, kind) }
    }

    fun onEvent(event: ReadingEditEvent) {
        val (before, after) = dispatch(event)
        if (event == ReadingEditEvent.Save && before is ReadingEditUiState.Editing && after is ReadingEditUiState.Saving) {
            val draft = ReadingForms.draft(after.form, zone())
            val id = after.form.id
            job = viewModelScope.launch { dispatch(ReadingEditResult.SaveDone(guarded { data.saveManual(id, draft) })) }
        }
    }

    private fun clock(): EditClock = EditClock(now(), zone())

    private fun wipe() {
        _state.value = ReadingEditUiState.Closed
        job?.cancel()
    }

    private fun dispatch(action: ReadingEditAction): Pair<ReadingEditUiState, ReadingEditUiState> {
        val clock = clock()
        while (true) {
            val before = _state.value
            val after = ReadingEditReducer.reduce(before, action, clock)
            if (_state.compareAndSet(before, after)) return before to after
        }
    }

    override fun onCleared() {
        closeHandle.dispose()
    }
}
