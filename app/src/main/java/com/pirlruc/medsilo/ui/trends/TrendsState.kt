package com.pirlruc.medsilo.ui.trends

import com.pirlruc.medsilo.data.TrendableAnalyte
import com.pirlruc.medsilo.domain.lab.NameNormalizer
import com.pirlruc.medsilo.domain.lab.trend.Trend
import com.pirlruc.medsilo.ui.records.Load

/** The list of analytes that have confirmed results (CUI-ARCH-001). [Closed] is terminal. */
sealed interface TrendsUiState {
    /** [items] by catalogue order; [query] filters them by name or alias, folding case and accents. */
    data class Open(val items: Load<List<TrendableAnalyte>> = Load.Loading, val query: String = "") : TrendsUiState {
        /** The items that match [query]. */
        val visible: List<TrendableAnalyte>
            get() {
                val all = (items as? Load.Ready)?.value.orEmpty()
                val key = NameNormalizer.key(query)
                if (key.isEmpty()) return all
                return all.filter { item ->
                    val analyte = item.analyte
                    (listOf(analyte.namePt, analyte.nameEn) + analyte.aliases).any { NameNormalizer.key(it).contains(key) }
                }
            }
    }

    /** The vault closed: the list was dropped. Terminal. */
    data object Closed : TrendsUiState
}

/** Anything the trends list reducer handles. */
sealed interface TrendsAction

/** What the person did on the trends list. */
sealed interface TrendsEvent : TrendsAction {
    data class Search(val text: String) : TrendsEvent

    data object Retry : TrendsEvent
}

/** What came back from the database. */
data class TrendsLoaded(val items: Load<List<TrendableAnalyte>>) : TrendsAction

/** The one reducer of the trends list. Pure. */
object TrendsReducer {
    fun reduce(state: TrendsUiState, action: TrendsAction): TrendsUiState = when (state) {
        TrendsUiState.Closed -> state
        is TrendsUiState.Open -> when (action) {
            is TrendsEvent.Search -> state.copy(query = action.text)
            TrendsEvent.Retry -> state.copy(items = Load.Loading)
            is TrendsLoaded -> state.copy(items = action.items)
        }
    }
}

/** One analyte's trend (CUI-ARCH-001). [Closed] is terminal. */
sealed interface TrendDetailUiState {
    data object Loading : TrendDetailUiState

    /** Reading failed, for example because the database closed. */
    data object Failed : TrendDetailUiState

    /** The catalogue does not know the analyte, or it has no results any more. */
    data object Missing : TrendDetailUiState

    /** [selectedId] is the result whose row was tapped; its marker is ringed on the chart. */
    data class Ready(val trend: Trend, val selectedId: String? = null) : TrendDetailUiState

    /** The vault closed: the trend was dropped. Terminal. */
    data object Closed : TrendDetailUiState
}

/** Anything the trend reducer handles. */
sealed interface TrendDetailAction

/** What the person did on the trend screen. */
sealed interface TrendDetailEvent : TrendDetailAction {
    /** Tapping the selected row again clears the selection. */
    data class Select(val resultId: String) : TrendDetailEvent

    data object Retry : TrendDetailEvent
}

/** The trend as read; null for an unknown analyte, [failed] when the read threw. */
data class TrendLoaded(val trend: Trend?, val failed: Boolean = false) : TrendDetailAction

/** The one reducer of the trend screen. Pure. */
object TrendDetailReducer {
    fun reduce(state: TrendDetailUiState, action: TrendDetailAction): TrendDetailUiState = when {
        state == TrendDetailUiState.Closed -> state
        action is TrendLoaded -> loaded(state, action)
        action == TrendDetailEvent.Retry -> if (state == TrendDetailUiState.Failed) TrendDetailUiState.Loading else state
        action is TrendDetailEvent.Select && state is TrendDetailUiState.Ready ->
            state.copy(selectedId = action.resultId.takeIf { it != state.selectedId })
        else -> state
    }

    private fun loaded(state: TrendDetailUiState, action: TrendLoaded): TrendDetailUiState {
        val trend = action.trend
        return when {
            action.failed -> TrendDetailUiState.Failed
            trend == null || (trend.points.isEmpty() && trend.unplotted.isEmpty()) -> TrendDetailUiState.Missing
            else -> {
                val selected = (state as? TrendDetailUiState.Ready)?.selectedId?.takeIf { id -> trend.points.any { it.resultId == id } }
                TrendDetailUiState.Ready(trend, selected)
            }
        }
    }
}
