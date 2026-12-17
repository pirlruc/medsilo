package com.pirlruc.medsilo.ui.medication

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.data.DoseHistoryEntry
import com.pirlruc.medsilo.ui.records.ConfirmDialog
import com.pirlruc.medsilo.ui.records.ErrorState
import com.pirlruc.medsilo.ui.records.Load
import com.pirlruc.medsilo.ui.records.LoadingState
import com.pirlruc.medsilo.ui.records.MessageState
import com.pirlruc.medsilo.ui.records.RecordsText
import com.pirlruc.medsilo.ui.records.RecordsTopBar
import com.pirlruc.medsilo.ui.records.TouchTarget
import com.pirlruc.medsilo.ui.records.currentLocale

/** One medicine's recorded doses, newest first, with where each was recorded. An as-needed dose can be removed. */
@Composable
fun DoseHistoryScreen(state: DoseHistoryUiState, onEvent: (DoseHistoryEvent) -> Unit, onBack: () -> Unit) {
    LazyColumn(
        Modifier.fillMaxSize().testTag(MedicationTags.HISTORY),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item { RecordsTopBar(stringResource(R.string.med_history_title), onBack) }
        when (state) {
            DoseHistoryUiState.Closed -> item { MessageState(stringResource(R.string.med_closed), MedicationTags.CLOSED) }
            is DoseHistoryUiState.Open -> {
                state.message?.let { message -> item { MessageCard(message) { onEvent(DoseHistoryEvent.DismissMessage) } } }
                when (val view = state.view) {
                    Load.Loading -> item { LoadingState() }
                    Load.Failed -> item { ErrorState(stringResource(R.string.med_history_failed)) { onEvent(DoseHistoryEvent.Retry) } }
                    is Load.Ready -> ready(view.value, state.busy, onEvent)
                }
            }
        }
    }
    if (state is DoseHistoryUiState.Open && state.confirmRemove != null) {
        ConfirmDialog(
            title = stringResource(R.string.med_prn_remove_title),
            body = stringResource(R.string.med_prn_remove_body),
            confirm = stringResource(R.string.med_prn_remove_confirm),
            onConfirm = { onEvent(DoseHistoryEvent.ConfirmRemove) },
            onDismiss = { onEvent(DoseHistoryEvent.DismissRemove) },
        )
    }
}

private fun LazyListScope.ready(view: HistoryView, busy: Boolean, onEvent: (DoseHistoryEvent) -> Unit) {
    val medication = view.medication
    if (medication == null) {
        item { MessageState(stringResource(R.string.med_missing), MedicationTags.MISSING) }
        return
    }
    item { Text(medication.label, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis) }
    item { Hint(stringResource(R.string.med_history_note)) }
    if (view.entries.isEmpty()) {
        item { MessageState(stringResource(R.string.med_history_empty), MedicationTags.HISTORY_EMPTY) }
    } else {
        items(view.entries, key = { it.id }) { entry ->
            when (entry) {
                is DoseHistoryEntry.Planned -> PlannedRow(entry)
                is DoseHistoryEntry.AsNeeded -> AsNeededRow(entry, medication.doseUnitsText, !busy) {
                    onEvent(DoseHistoryEvent.AskRemove(entry.id))
                }
            }
        }
    }
    item { MedicationDisclaimer() }
}

@Composable
private fun PlannedRow(entry: DoseHistoryEntry.Planned) {
    val locale = currentLocale()
    val slot = entry.log.slot
    Card(Modifier.fillMaxWidth().testTag(MedicationTags.historyRow(entry.id))) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(RecordsText.day(slot.epochDay, locale), style = MaterialTheme.typography.titleSmall)
                Text(MedicationText.clock(slot.minute, locale), style = MaterialTheme.typography.titleSmall)
            }
            Text(stringResource(MedicationText.status(entry.log.outcome)), style = MaterialTheme.typography.labelLarge)
            Text(
                stringResource(if (entry.fromReminder) R.string.med_history_reminder else R.string.med_history_app),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

/** Day, time, "Taken (as needed)", the amount when entered, where it was recorded, and Remove. */
@Composable
private fun AsNeededRow(entry: DoseHistoryEntry.AsNeeded, unitsText: String, enabled: Boolean, onRemove: () -> Unit) {
    val locale = currentLocale()
    val dose = entry.dose
    Card(Modifier.fillMaxWidth().testTag(MedicationTags.historyRow(entry.id))) {
        Column(Modifier.padding(start = 16.dp, top = 16.dp, end = 8.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(RecordsText.day(dose.localDay(), locale), style = MaterialTheme.typography.titleSmall)
                Text(MedicationText.clock(dose.localMinute(), locale), style = MaterialTheme.typography.titleSmall)
            }
            Text(stringResource(R.string.med_history_as_needed), style = MaterialTheme.typography.labelLarge)
            dose.units?.let { Text(stringResource(R.string.med_amount_unit, MedicationText.units(it), unitsText)) }
            Text(stringResource(R.string.med_history_app), style = MaterialTheme.typography.bodySmall)
            TextButton(
                onClick = onRemove,
                enabled = enabled,
                modifier = Modifier.heightIn(min = TouchTarget).testTag(MedicationTags.historyRemove(entry.id)),
            ) { Text(stringResource(R.string.med_prn_remove), color = MaterialTheme.colorScheme.error) }
        }
    }
}
