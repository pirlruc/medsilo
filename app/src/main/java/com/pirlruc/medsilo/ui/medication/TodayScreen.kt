package com.pirlruc.medsilo.ui.medication

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.data.AsNeededEntry
import com.pirlruc.medsilo.data.SlotEntry
import com.pirlruc.medsilo.domain.medication.DoseOutcome
import com.pirlruc.medsilo.ui.records.ErrorState
import com.pirlruc.medsilo.ui.records.Load
import com.pirlruc.medsilo.ui.records.LoadingState
import com.pirlruc.medsilo.ui.records.MessageState
import com.pirlruc.medsilo.ui.records.RecordsText
import com.pirlruc.medsilo.ui.records.RecordsTopBar
import com.pirlruc.medsilo.ui.records.TouchTarget
import com.pirlruc.medsilo.ui.records.currentLocale
import com.pirlruc.medsilo.ui.reminders.ReminderAttentionRow

/**
 * Today's planned doses with Taken and Skip. The status words are Taken, Skipped and Not logged, nothing else.
 * [reminderNote] adds one neutral row leading to the reminder settings when notifications or exact timing are off.
 */
@Composable
fun TodayScreen(
    state: TodayUiState,
    onEvent: (TodayEvent) -> Unit,
    onBack: () -> Unit,
    reminderNote: Boolean = false,
    onLogDose: (medicationId: String) -> Unit = {},
    onReminders: () -> Unit = {},
) {
    LazyColumn(
        Modifier.fillMaxSize().testTag(MedicationTags.TODAY),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item { RecordsTopBar(stringResource(R.string.med_today), onBack) }
        when (state) {
            TodayUiState.Closed -> item { MessageState(stringResource(R.string.med_closed), MedicationTags.CLOSED) }
            is TodayUiState.Open -> open(state, onEvent, if (reminderNote) onReminders else null, onLogDose)
        }
    }
}

private fun LazyListScope.open(
    state: TodayUiState.Open,
    onEvent: (TodayEvent) -> Unit,
    onReminders: (() -> Unit)?,
    onLogDose: (String) -> Unit,
) {
    item { Text(RecordsText.day(state.day, currentLocale()), style = MaterialTheme.typography.titleMedium) }
    onReminders?.let { item { ReminderAttentionRow(it) } }
    state.message?.let { message -> item { MessageCard(message) { onEvent(TodayEvent.DismissMessage) } } }
    when (val slots = state.slots) {
        Load.Loading -> item { LoadingState() }
        Load.Failed -> item { ErrorState(stringResource(R.string.med_today_failed)) { onEvent(TodayEvent.Retry) } }
        is Load.Ready -> if (slots.value.isEmpty()) {
            item { MessageState(stringResource(R.string.med_today_empty), MedicationTags.TODAY_EMPTY) }
        } else {
            item { Hint(stringResource(R.string.med_today_hint)) }
            items(slots.value, key = { MedicationTags.slot(it.slot) }) { entry -> SlotCard(entry, entry.slot in state.pending, onEvent) }
        }
    }
    asNeeded(state.asNeeded, onEvent, onLogDose)
    item { MedicationDisclaimer() }
}

/** The "As needed" section: one card per active as-needed medicine. It shows with or without planned doses. */
private fun LazyListScope.asNeeded(loaded: Load<List<AsNeededEntry>>, onEvent: (TodayEvent) -> Unit, onLogDose: (String) -> Unit) {
    when (loaded) {
        Load.Loading -> Unit
        Load.Failed -> item { ErrorState(stringResource(R.string.med_prn_failed)) { onEvent(TodayEvent.Retry) } }
        is Load.Ready -> if (loaded.value.isNotEmpty()) {
            item { SectionTitle(stringResource(R.string.med_as_needed)) }
            items(loaded.value, key = { MedicationTags.prnCard(it.medicationId) }) { AsNeededCard(it) { onLogDose(it.medicationId) } }
        }
    }
}

/** The medicine's label, the times (with the amount when entered) logged today, or "Nothing logged today", and the button. */
@Composable
private fun AsNeededCard(entry: AsNeededEntry, onLogDose: () -> Unit) {
    val locale = currentLocale()
    Card(Modifier.fillMaxWidth().testTag(MedicationTags.prnCard(entry.medicationId))) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(entry.label, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (entry.doses.isEmpty()) {
                Text(stringResource(R.string.med_prn_none_today), modifier = Modifier.testTag(MedicationTags.prnNone(entry.medicationId)))
            }
            entry.doses.forEach { dose ->
                Text(
                    doseLine(dose, entry.unitsText, locale),
                    modifier = Modifier.testTag(MedicationTags.prnTime(dose.id)),
                )
            }
            FilledTonalButton(
                onClick = onLogDose,
                modifier = Modifier.heightIn(min = TouchTarget).testTag(MedicationTags.prnLogDose(entry.medicationId)),
            ) { Text(stringResource(R.string.med_prn_log)) }
        }
    }
}

@Composable
private fun SlotCard(entry: SlotEntry, pending: Boolean, onEvent: (TodayEvent) -> Unit) {
    val locale = currentLocale()
    val slot = entry.slot
    Card(Modifier.fillMaxWidth().testTag(MedicationTags.slot(slot))) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row {
                Text(
                    MedicationText.clock(slot.minute, locale),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(end = 12.dp),
                )
                Text(entry.label, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Text(stringResource(R.string.med_amount_unit, MedicationText.units(entry.doseUnits), entry.unitsText))
            Text(
                stringResource(MedicationText.status(entry.outcome)),
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.testTag(MedicationTags.status(slot)),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutcomeButton(
                    stringResource(R.string.med_log_taken),
                    entry.outcome == DoseOutcome.TAKEN,
                    !pending,
                    MedicationTags.taken(slot),
                ) {
                    onEvent(TodayEvent.Log(slot, DoseOutcome.TAKEN))
                }
                OutcomeButton(
                    stringResource(R.string.med_log_skip),
                    entry.outcome == DoseOutcome.SKIPPED,
                    !pending,
                    MedicationTags.skipDose(slot),
                ) {
                    onEvent(TodayEvent.Log(slot, DoseOutcome.SKIPPED))
                }
            }
        }
    }
}

/** The recorded outcome's button is filled; the other is outlined. Both stay enabled so a choice can be changed. */
@Composable
private fun OutcomeButton(label: String, chosen: Boolean, enabled: Boolean, tag: String, onClick: () -> Unit) {
    val modifier = Modifier.heightIn(min = TouchTarget).testTag(tag)
    if (chosen) {
        FilledTonalButton(onClick = onClick, enabled = enabled, modifier = modifier) { Text(label) }
    } else {
        OutlinedButton(onClick = onClick, enabled = enabled, modifier = modifier) { Text(label) }
    }
}
