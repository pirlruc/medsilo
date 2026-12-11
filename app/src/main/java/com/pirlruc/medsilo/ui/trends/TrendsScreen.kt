package com.pirlruc.medsilo.ui.trends

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.data.TrendableAnalyte
import com.pirlruc.medsilo.ui.records.ErrorState
import com.pirlruc.medsilo.ui.records.Load
import com.pirlruc.medsilo.ui.records.LoadingState
import com.pirlruc.medsilo.ui.records.MessageState
import com.pirlruc.medsilo.ui.records.RecordsText
import com.pirlruc.medsilo.ui.records.RecordsTopBar
import com.pirlruc.medsilo.ui.records.TouchTarget
import com.pirlruc.medsilo.ui.records.currentLocale
import com.pirlruc.medsilo.ui.records.lab.LabText

/** Analytes with confirmed lab results; a row opens that analyte's trend. */
@Composable
fun TrendsScreen(state: TrendsUiState, onEvent: (TrendsEvent) -> Unit, onOpen: (String) -> Unit, onBack: () -> Unit) {
    LazyColumn(
        Modifier.fillMaxSize().testTag(TrendsTags.LIST),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item { RecordsTopBar(stringResource(R.string.trends_title), onBack) }
        when (state) {
            TrendsUiState.Closed -> item { MessageState(stringResource(R.string.readings_closed), TrendsTags.CLOSED) }
            is TrendsUiState.Open -> open(state, onEvent, onOpen)
        }
    }
}

private fun LazyListScope.open(state: TrendsUiState.Open, onEvent: (TrendsEvent) -> Unit, onOpen: (String) -> Unit) {
    when (val items = state.items) {
        Load.Loading -> item { LoadingState() }
        Load.Failed -> item { ErrorState(stringResource(R.string.trends_load_failed)) { onEvent(TrendsEvent.Retry) } }
        is Load.Ready -> if (items.value.isEmpty()) {
            item { MessageState(stringResource(R.string.trends_empty), TrendsTags.EMPTY) }
        } else {
            item { SearchField(state.query, onEvent) }
            val visible = state.visible
            if (visible.isEmpty()) item { MessageState(stringResource(R.string.trends_no_matches), TrendsTags.NO_MATCHES) }
            items(visible, key = { it.analyte.id }) { AnalyteRow(it) { onOpen(it.analyte.id) } }
        }
    }
}

@Composable
private fun SearchField(query: String, onEvent: (TrendsEvent) -> Unit) {
    // In-window, never inside a dialog (wave-3 pitfall).
    OutlinedTextField(
        value = query,
        onValueChange = { onEvent(TrendsEvent.Search(it)) },
        label = { Text(stringResource(R.string.trends_search)) },
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag(TrendsTags.SEARCH),
    )
}

@Composable
private fun AnalyteRow(item: TrendableAnalyte, onClick: () -> Unit) {
    val locale = currentLocale()
    Card(
        Modifier.fillMaxWidth().heightIn(min = TouchTarget).clickable(onClick = onClick).testTag(TrendsTags.analyte(item.analyte.id)),
    ) {
        Column(Modifier.padding(16.dp).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(LabText.name(item.analyte, locale), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                pluralStringResource(R.plurals.trends_results, item.results, item.results, RecordsText.day(item.lastEpochDay, locale)),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
