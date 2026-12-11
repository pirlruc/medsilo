package com.pirlruc.medsilo.ui.records

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pirlruc.medsilo.domain.record.MedicalRecord
import com.pirlruc.medsilo.domain.record.RecordQuery
import com.pirlruc.medsilo.domain.record.RecordType
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Something being read from the database. */
sealed interface Load<out T> {
    data object Loading : Load<Nothing>

    /** Reading failed, for example because the database closed on lock. */
    data object Failed : Load<Nothing>

    data class Ready<out T>(val value: T) : Load<T>
}

data class RecordsListUiState(
    val query: RecordQuery = RecordQuery(),
    val records: Load<List<MedicalRecord>> = Load.Loading,
    val tags: List<String> = emptyList(),
    /** The vault closed (lock, eviction, person switch): the list was dropped and takes no more results. Terminal. */
    val wiped: Boolean = false,
) {
    /** True when any filter is set, so an empty result reads "no matches" instead of "no records yet". */
    val filtering: Boolean get() = query != RecordQuery()
}

sealed interface RecordsListEvent {
    data class Search(val text: String) : RecordsListEvent

    data class ToggleType(val type: RecordType) : RecordsListEvent

    data class ToggleTag(val tag: String) : RecordsListEvent

    data class SetFrom(val epochDay: Long?) : RecordsListEvent

    data class SetTo(val epochDay: Long?) : RecordsListEvent

    data object ClearFilters : RecordsListEvent

    data object Retry : RecordsListEvent
}

/** How a list event changes the query. Pure; property-tested. The range never ends before it starts. */
object RecordsFilter {
    fun reduce(query: RecordQuery, event: RecordsListEvent): RecordQuery = when (event) {
        is RecordsListEvent.Search -> query.copy(text = event.text)
        is RecordsListEvent.ToggleType -> query.copy(types = toggle(query.types, event.type))
        is RecordsListEvent.ToggleTag -> query.copy(tags = toggle(query.tags, event.tag))
        is RecordsListEvent.SetFrom -> setFrom(query, event.epochDay)
        is RecordsListEvent.SetTo -> setTo(query, event.epochDay)
        RecordsListEvent.ClearFilters -> RecordQuery()
        RecordsListEvent.Retry -> query
    }

    private fun <T> toggle(set: Set<T>, item: T): Set<T> = if (item in set) set - item else set + item

    private fun setFrom(query: RecordQuery, day: Long?): RecordQuery {
        val to = query.toEpochDay
        return query.copy(fromEpochDay = day, toEpochDay = if (day != null && to != null && to < day) day else to)
    }

    private fun setTo(query: RecordQuery, day: Long?): RecordQuery {
        val from = query.fromEpochDay
        return query.copy(toEpochDay = day, fromEpochDay = if (day != null && from != null && from > day) day else from)
    }
}

/** One person's records list with search and filters (CUI-ARCH-001). */
class RecordsListViewModel(private val data: RecordsData) : ViewModel() {
    private val query = MutableStateFlow(RecordQuery())
    private val retries = MutableStateFlow(0)
    private val _state = MutableStateFlow(RecordsListUiState())
    val state: StateFlow<RecordsListUiState> = _state.asStateFlow()

    /** Drops the loaded records when the vault closes. Declared before [init] so an already-closed vault wipes at once. */
    private val closeHandle: DisposableHandle = data.onVaultClosed { _state.value = RecordsListUiState(wiped = true) }

    /** Applies [change] unless the list was wiped: a wiped list never comes back and late results are ignored. */
    private fun settle(change: (RecordsListUiState) -> RecordsListUiState) {
        _state.update { if (it.wiped) it else change(it) }
    }

    init {
        viewModelScope.launch {
            combine(query, retries) { current, _ -> current }.collectLatest { current ->
                settle { it.copy(query = current) }
                data.observeRecords(current)
                    .map<List<MedicalRecord>, Load<List<MedicalRecord>>> { Load.Ready(it) }
                    .onStart { emit(Load.Loading) }
                    .catch { emit(Load.Failed) }
                    .collect { load -> settle { it.copy(records = load) } }
            }
        }
        viewModelScope.launch {
            data.observeTags()
                .catch { emit(emptyList()) }
                .collect { tags -> settle { it.copy(tags = tags) } }
        }
    }

    fun onEvent(event: RecordsListEvent) {
        if (_state.value.wiped) return
        if (event == RecordsListEvent.Retry) retries.update { it + 1 }
        query.update { RecordsFilter.reduce(it, event) }
    }

    override fun onCleared() {
        closeHandle.dispose()
    }
}
