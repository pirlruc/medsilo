package com.pirlruc.medsilo.ui.readings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.domain.reading.ReadingKind
import com.pirlruc.medsilo.ui.lock.SecureFlagPolicy
import com.pirlruc.medsilo.ui.records.ConfirmDialog
import com.pirlruc.medsilo.ui.records.ErrorState
import com.pirlruc.medsilo.ui.records.Load
import com.pirlruc.medsilo.ui.records.LoadingState
import com.pirlruc.medsilo.ui.records.MessageState
import com.pirlruc.medsilo.ui.records.RecordsTopBar
import com.pirlruc.medsilo.ui.records.TouchTarget

/**
 * The readings overview: kind, window, chart, glucose statistics, readings by day, and recent imports with Undo.
 * Values are shown as recorded; the display range is a setting with no alarm and no judgement (Q12).
 */
@Composable
fun ReadingsScreen(state: ReadingsUiState, onEvent: (ReadingsEvent) -> Unit, navigation: ReadingsNavigation) {
    Box(Modifier.fillMaxSize().testTag(ReadingsTags.SCREEN)) {
        LazyColumn(
            Modifier.fillMaxSize().testTag(ReadingsTags.LIST),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item { RecordsTopBar(stringResource(R.string.readings_title), navigation.back) }
            when (state) {
                ReadingsUiState.Closed -> item { MessageState(stringResource(R.string.readings_closed), ReadingsTags.CLOSED) }
                is ReadingsUiState.Open -> open(state, onEvent, navigation)
            }
        }
        if (state is ReadingsUiState.Open && state.panel == null) {
            ExtendedFloatingActionButton(
                onClick = { navigation.add(state.kind) },
                icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                text = { Text(stringResource(R.string.readings_add)) },
                modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp).testTag(ReadingsTags.ADD),
            )
        }
    }
    if (state is ReadingsUiState.Open) Dialogs(state, onEvent)
}

private fun LazyListScope.open(state: ReadingsUiState.Open, onEvent: (ReadingsEvent) -> Unit, navigation: ReadingsNavigation) {
    item { KindSelector(state.kind, onEvent) }
    item { WindowChips(state.days, onEvent) }
    item { Actions(state.kind, onEvent, navigation) }
    state.notice?.let { notice -> item { NoticeCard(notice, onEvent) } }
    val panel = state.panel
    if (panel is ReadingsPanel.Settings) {
        item { SettingsPanel(panel.form, onEvent) }
        return
    }
    when (val view = state.view) {
        Load.Loading -> item { LoadingState() }
        Load.Failed -> item { ErrorState(stringResource(R.string.readings_load_failed)) { onEvent(ReadingsEvent.Retry) } }
        is Load.Ready -> view(view.value, state, onEvent, navigation)
    }
    if (state.imports.isNotEmpty()) {
        item { SectionTitle(stringResource(R.string.readings_imports), ReadingsTags.IMPORTS) }
        items(state.imports, key = { it.batchId }) { batch -> ImportRow(batch, enabled = !state.busy, onEvent) }
    }
    item { Disclaimer() }
}

private fun LazyListScope.view(
    view: ReadingsView,
    state: ReadingsUiState.Open,
    onEvent: (ReadingsEvent) -> Unit,
    navigation: ReadingsNavigation,
) {
    if (view.count == 0) {
        item { MessageState(stringResource(R.string.readings_empty), ReadingsTags.EMPTY) }
        return
    }
    if (view.truncated) {
        item {
            Text(
                stringResource(R.string.readings_truncated, view.count),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag(ReadingsTags.TRUNCATED),
            )
        }
    }
    item { ChartCard(view, state.setting, onEvent) }
    view.stats?.let { stats -> item { StatsCard(stats, state.setting) } }
    view.days.forEach { group ->
        val open = view.kind != ReadingKind.GLUCOSE || group.epochDay == state.openDay
        item(key = "day_${group.epochDay}") { DayHeader(group, view.kind, state.setting.displayUnit, open, onEvent) }
        if (open) {
            items(group.readings, key = { it.id }) { reading ->
                ReadingRow(reading, state.setting.displayUnit, enabled = !state.busy, onEvent, navigation)
            }
        }
    }
}

@Composable
private fun KindSelector(selected: ReadingKind, onEvent: (ReadingsEvent) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ReadingKind.entries.forEach { kind ->
            FilterChip(
                selected = kind == selected,
                onClick = { onEvent(ReadingsEvent.SelectKind(kind)) },
                label = { Text(stringResource(ReadingsText.kind(kind))) },
                modifier = Modifier.heightIn(min = TouchTarget).testTag(ReadingsTags.kind(kind)),
            )
        }
    }
}

@Composable
private fun WindowChips(selected: Int, onEvent: (ReadingsEvent) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ReadingsViews.WINDOWS.forEach { days ->
            FilterChip(
                selected = days == selected,
                onClick = { onEvent(ReadingsEvent.SelectDays(days)) },
                label = { Text(pluralStringResource(R.plurals.readings_days, days, days)) },
                modifier = Modifier.heightIn(min = TouchTarget).testTag(ReadingsTags.days(days)),
            )
        }
    }
}

@Composable
private fun Actions(kind: ReadingKind, onEvent: (ReadingsEvent) -> Unit, navigation: ReadingsNavigation) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (kind == ReadingKind.GLUCOSE) {
            ActionButton(stringResource(R.string.readings_import_file), ReadingsTags.IMPORT_FILE, navigation.importFile)
        }
        ActionButton(stringResource(R.string.readings_import_health), ReadingsTags.IMPORT_HEALTH, navigation.importHealth)
        if (kind == ReadingKind.GLUCOSE) {
            ActionButton(stringResource(R.string.readings_display_settings), ReadingsTags.SETTINGS) { onEvent(ReadingsEvent.OpenSettings) }
        }
    }
}

@Composable
private fun ActionButton(label: String, tag: String, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = Modifier.heightIn(min = TouchTarget).testTag(tag)) { Text(label) }
}

@Composable
private fun NoticeCard(notice: ReadingsNotice, onEvent: (ReadingsEvent) -> Unit) {
    val text = when (notice) {
        ReadingsNotice.Deleted -> stringResource(R.string.readings_deleted)
        ReadingsNotice.NotFound -> stringResource(R.string.readings_not_found)
        ReadingsNotice.Failed -> stringResource(R.string.readings_failed)
        is ReadingsNotice.Undone -> pluralStringResource(R.plurals.readings_undone, notice.count, notice.count)
    }
    Card(Modifier.fillMaxWidth().testTag(ReadingsTags.NOTICE)) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).padding(vertical = 12.dp))
            TextButton(
                onClick = { onEvent(ReadingsEvent.DismissNotice) },
                modifier = Modifier.heightIn(min = TouchTarget).testTag(ReadingsTags.NOTICE_DISMISS),
            ) { Text(stringResource(R.string.action_dismiss)) }
        }
    }
}

@Composable
private fun Disclaimer() {
    Text(
        stringResource(R.string.readings_disclaimer),
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(top = 8.dp).testTag(ReadingsTags.DISCLAIMER),
    )
}

@Composable
private fun Dialogs(state: ReadingsUiState.Open, onEvent: (ReadingsEvent) -> Unit) {
    when (val confirm = state.confirm) {
        is ReadingsConfirm.Delete -> ConfirmDialog(
            title = stringResource(R.string.readings_delete_title),
            body = stringResource(R.string.readings_delete_body),
            confirm = stringResource(R.string.readings_delete),
            onConfirm = { onEvent(ReadingsEvent.Confirm) },
            onDismiss = { onEvent(ReadingsEvent.DismissConfirm) },
        )
        is ReadingsConfirm.Undo -> ConfirmDialog(
            title = stringResource(R.string.readings_undo_title),
            body = pluralStringResource(R.plurals.readings_undo_body, confirm.rows, confirm.rows),
            confirm = stringResource(R.string.readings_undo),
            onConfirm = { onEvent(ReadingsEvent.Confirm) },
            onDismiss = { onEvent(ReadingsEvent.DismissConfirm) },
        )
        null -> Unit
    }
    if (state.panel == ReadingsPanel.Info) RangeInfoDialog { onEvent(ReadingsEvent.ClosePanel) }
}

/** Where the default display range comes from. It cites the consensus as that source only. */
@Composable
private fun RangeInfoDialog(onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        modifier = Modifier.semantics { testTagsAsResourceId = true }.testTag(ReadingsTags.INFO),
        title = { Text(stringResource(R.string.readings_info_title)) },
        text = {
            SecureFlagPolicy.SecureOn()
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.readings_info_body))
                Text(stringResource(R.string.readings_info_source), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(onClick = onClose, modifier = Modifier.testTag(ReadingsTags.INFO_CLOSE)) { Text(stringResource(R.string.action_ok)) }
        },
    )
}
