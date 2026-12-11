package com.pirlruc.medsilo.ui.trends

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pirlruc.medsilo.data.TrendableAnalyte
import com.pirlruc.medsilo.domain.lab.trend.Trend
import com.pirlruc.medsilo.ui.records.Load
import com.pirlruc.medsilo.ui.records.RecordsData
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Analytes with confirmed results, for the person whose records are open. Held in memory only; when the vault closes
 * the state becomes [TrendsUiState.Closed] for good and late results are ignored.
 */
class TrendsViewModel(private val data: RecordsData) : ViewModel() {
    private val _state = MutableStateFlow<TrendsUiState>(TrendsUiState.Open())
    val state: StateFlow<TrendsUiState> = _state.asStateFlow()

    @Volatile
    private var job: Job? = null

    /** Wipes the list when the vault closes. Declared before [init]. */
    private val closeHandle: DisposableHandle = data.onVaultClosed(::wipe)

    init {
        load()
    }

    fun onEvent(event: TrendsEvent) {
        dispatch(event)
        if (event == TrendsEvent.Retry && _state.value != TrendsUiState.Closed) load()
    }

    private fun wipe() {
        _state.value = TrendsUiState.Closed
        job?.cancel()
    }

    private fun dispatch(action: TrendsAction) {
        while (true) {
            val before = _state.value
            if (_state.compareAndSet(before, TrendsReducer.reduce(before, action))) return
        }
    }

    private fun load() {
        job?.cancel()
        job = viewModelScope.launch {
            data.observeTrendable()
                .map<List<TrendableAnalyte>, Load<List<TrendableAnalyte>>> { Load.Ready(it) }
                .catch { emit(Load.Failed) }
                .collect { dispatch(TrendsLoaded(it)) }
        }
    }

    override fun onCleared() {
        closeHandle.dispose()
    }
}

/** One analyte's trend over every confirmed result. Same wipe rule as [TrendsViewModel]. */
class TrendDetailViewModel(private val analyteId: String, private val data: RecordsData) : ViewModel() {
    private val _state = MutableStateFlow<TrendDetailUiState>(TrendDetailUiState.Loading)
    val state: StateFlow<TrendDetailUiState> = _state.asStateFlow()

    @Volatile
    private var job: Job? = null

    /** Wipes the trend when the vault closes. Declared before [init]. */
    private val closeHandle: DisposableHandle = data.onVaultClosed(::wipe)

    init {
        load()
    }

    fun onEvent(event: TrendDetailEvent) {
        val before = _state.value
        dispatch(event)
        if (event == TrendDetailEvent.Retry && before == TrendDetailUiState.Failed) load()
    }

    private fun wipe() {
        _state.value = TrendDetailUiState.Closed
        job?.cancel()
    }

    private fun dispatch(action: TrendDetailAction) {
        while (true) {
            val before = _state.value
            if (_state.compareAndSet(before, TrendDetailReducer.reduce(before, action))) return
        }
    }

    private fun load() {
        job?.cancel()
        job = viewModelScope.launch {
            data.observeTrend(analyteId)
                .map<Trend?, TrendLoaded> { TrendLoaded(it) }
                .catch { emit(TrendLoaded(null, failed = true)) }
                .collect { dispatch(it) }
        }
    }

    override fun onCleared() {
        closeHandle.dispose()
    }
}
