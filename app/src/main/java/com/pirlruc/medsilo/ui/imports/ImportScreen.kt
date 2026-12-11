package com.pirlruc.medsilo.ui.imports

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.domain.reading.GlucoseUnit
import com.pirlruc.medsilo.domain.reading.ReadingSource
import com.pirlruc.medsilo.domain.reading.csv.CsvNeed
import com.pirlruc.medsilo.domain.reading.csv.DateOrder
import com.pirlruc.medsilo.ui.health.HealthRationaleContent
import com.pirlruc.medsilo.ui.readings.ReadingsTags
import com.pirlruc.medsilo.ui.readings.ReadingsText
import com.pirlruc.medsilo.ui.records.MessageState
import com.pirlruc.medsilo.ui.records.RecordsTopBar
import com.pirlruc.medsilo.ui.records.TouchTarget
import com.pirlruc.medsilo.ui.records.currentLocale
import java.time.ZoneId

/**
 * Import readings from a file or from Health Connect, into [personName]'s records only. Nothing is saved until
 * Confirm; the preview shows counts, the date range, the zone, the open choices and at most ten sample rows.
 */
@Composable
fun ImportScreen(state: ImportUiState, personName: String, onEvent: (ImportEvent) -> Unit, actions: ImportActions) {
    val health = state.origin == ImportOrigin.HEALTH_CONNECT
    if (health && state.step == ImportStep.Idle && state.health.showHow) {
        Column(Modifier.fillMaxSize().testTag(ImportTags.HOW_PANEL)) {
            Row(Modifier.padding(horizontal = 16.dp)) {
                TextButton(onClick = { onEvent(ImportEvent.ShowHow(false)) }, modifier = Modifier.testTag(ImportTags.HOW_CLOSE)) {
                    Text(stringResource(R.string.action_back))
                }
            }
            HealthRationaleContent(onOpenPolicy = actions.openPolicy)
        }
        return
    }
    val title = stringResource(if (health) R.string.import_title_health else R.string.import_title_file)
    Column(
        Modifier.fillMaxSize().padding(horizontal = 16.dp).verticalScroll(rememberScrollState()).testTag(ImportTags.SCREEN),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RecordsTopBar(title, actions.back)
        StepContent(state, personName, onEvent, actions)
    }
}

@Composable
private fun StepContent(state: ImportUiState, personName: String, onEvent: (ImportEvent) -> Unit, actions: ImportActions) {
    val health = state.origin == ImportOrigin.HEALTH_CONNECT
    when (val step = state.step) {
        ImportStep.Idle -> if (health) HealthPanelView(state.health, onEvent, actions) else FileStart(actions.pick)
        is ImportStep.Reading -> Busy(stringResource(R.string.import_reading), ImportTags.READING) {
            OutlinedButton(onClick = { onEvent(ImportEvent.Cancel) }, modifier = Modifier.testTag(ImportTags.CANCEL)) {
                Text(stringResource(R.string.action_cancel))
            }
        }
        is ImportStep.Preview -> PreviewView(step, personName, onEvent)
        is ImportStep.Saving -> Busy(stringResource(R.string.import_saving), ImportTags.SAVING) {}
        is ImportStep.Done -> DoneView(step, onEvent, actions.back)
        is ImportStep.Failed -> MessageState(stringResource(ImportText.failure(step.reason)), ImportTags.FAILED) {
            Button(
                onClick = { onEvent(ImportEvent.Cancel) },
                modifier = Modifier.heightIn(min = TouchTarget).testTag(ImportTags.RETRY),
            ) {
                Text(stringResource(R.string.action_retry))
            }
        }
        ImportStep.Closed -> MessageState(stringResource(R.string.import_closed), ImportTags.CLOSED)
    }
}

@Composable
private fun FileStart(pick: () -> Unit) {
    Text(stringResource(R.string.import_file_intro), style = MaterialTheme.typography.bodyLarge)
    Text(stringResource(R.string.import_file_kept), style = MaterialTheme.typography.bodyMedium)
    Button(onClick = pick, modifier = Modifier.fillMaxWidth().heightIn(min = TouchTarget).testTag(ImportTags.PICK)) {
        Text(stringResource(R.string.import_pick))
    }
}

@Composable
private fun Busy(text: String, tag: String, action: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().testTag(tag),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CircularProgressIndicator(Modifier.padding(16.dp))
        Text(text)
        action()
    }
}

@Composable
private fun PreviewView(step: ImportStep.Preview, personName: String, onEvent: (ImportEvent) -> Unit) {
    val summary = step.summary
    Column(Modifier.testTag(ImportTags.PREVIEW), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(
                R.string.import_source,
                stringResource(ReadingsText.source(summary.source)),
                stringResource(ReadingsText.kind(summary.kind)),
            ),
            style = MaterialTheme.typography.titleMedium,
        )
        Text(stringResource(R.string.import_into, personName), fontWeight = FontWeight.SemiBold)
        if (summary.needs.isNotEmpty()) Needs(step, onEvent) else Counts(summary)
        Text(stringResource(R.string.import_disclaimer), style = MaterialTheme.typography.bodySmall)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            TextButton(
                onClick = { onEvent(ImportEvent.Cancel) },
                modifier = Modifier.heightIn(min = TouchTarget).testTag(ImportTags.CANCEL),
            ) {
                Text(stringResource(R.string.action_cancel))
            }
            Button(
                onClick = { onEvent(ImportEvent.Confirm) },
                enabled = step.canConfirm,
                modifier = Modifier.heightIn(min = TouchTarget).testTag(ImportTags.CONFIRM),
            ) { Text(stringResource(R.string.import_confirm)) }
        }
    }
}

@Composable
private fun Needs(step: ImportStep.Preview, onEvent: (ImportEvent) -> Unit) {
    Column(Modifier.testTag(ImportTags.NEEDS), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.import_needs), style = MaterialTheme.typography.bodyLarge)
        if (CsvNeed.UNIT in step.summary.needs) {
            Text(stringResource(R.string.import_need_unit), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlucoseUnit.entries.forEach { unit ->
                    FilterChip(
                        selected = step.choices.unit == unit,
                        onClick = { onEvent(ImportEvent.ChooseUnit(unit)) },
                        label = { Text(unit.symbol) },
                        modifier = Modifier.heightIn(min = TouchTarget).testTag(ReadingsTags.unit(unit)),
                    )
                }
            }
        }
        if (CsvNeed.DATE_ORDER in step.summary.needs) {
            Text(stringResource(R.string.import_need_order), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DateOrder.entries.forEach { order ->
                    FilterChip(
                        selected = step.choices.dateOrder == order,
                        onClick = { onEvent(ImportEvent.ChooseOrder(order)) },
                        label = { Text(stringResource(ImportText.order(order))) },
                        modifier = Modifier.heightIn(min = TouchTarget).testTag(ImportTags.order(order)),
                    )
                }
            }
        }
    }
}

@Composable
private fun Counts(summary: ImportSummary) {
    val locale = currentLocale()
    val zone = ZoneId.of(summary.zone)
    val from = summary.from
    val to = summary.to
    val count = if (from == null || to == null) {
        stringResource(R.string.import_nothing)
    } else {
        pluralStringResource(
            R.plurals.import_count,
            summary.count,
            summary.count,
            ReadingsText.date(from, zone, locale),
            ReadingsText.date(to, zone, locale),
        )
    }
    Text(count, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.testTag(ImportTags.COUNT))
    if (summary.skipped > 0) {
        Column(Modifier.testTag(ImportTags.SKIPPED).semantics(mergeDescendants = true) {}) {
            Text(pluralStringResource(R.plurals.import_skipped, summary.skipped, summary.skipped))
            summary.reasons.forEach { reason ->
                val label = stringResource(ImportText.skipLabel(reason.reason))
                Text(stringResource(R.string.import_reason, label, reason.count))
            }
        }
    }
    Details(summary)
    summary.samples.forEachIndexed { index, row ->
        Row(Modifier.fillMaxWidth().testTag(ImportTags.sample(index))) {
            Text(
                ReadingsText.date(row.at, zone, locale) + " " + ReadingsText.time(row.at, row.offsetSec, locale),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
            Text(ImportText.sample(row, locale), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun Details(summary: ImportSummary) {
    val lines = listOfNotNull(
        stringResource(R.string.import_zone, summary.zone).takeIf { summary.source != ReadingSource.HEALTH_CONNECT },
        summary.unit?.let { stringResource(R.string.import_unit, it.symbol) },
        summary.dateOrder?.let { stringResource(R.string.import_order, stringResource(ImportText.order(it))) },
        stringResource(R.string.import_scans).takeIf { summary.source == ReadingSource.CSV_LIBREVIEW },
        stringResource(R.string.import_truncated).takeIf { summary.truncated },
        stringResource(R.string.import_samples).takeIf { summary.samples.isNotEmpty() },
    )
    lines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
}

@Composable
private fun DoneView(step: ImportStep.Done, onEvent: (ImportEvent) -> Unit, back: () -> Unit) {
    Card(Modifier.fillMaxWidth().testTag(ImportTags.DONE)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                pluralStringResource(R.plurals.import_added, step.added, step.added, step.skipped),
                style = MaterialTheme.typography.titleMedium,
            )
            when (step.undo) {
                UndoState.DONE -> Text(
                    pluralStringResource(R.plurals.readings_undone, step.undone, step.undone),
                    modifier = Modifier.testTag(ImportTags.UNDONE),
                )
                UndoState.FAILED -> Text(stringResource(R.string.readings_failed), color = MaterialTheme.colorScheme.error)
                else -> Unit
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (step.batchId != null && step.undo != UndoState.DONE) {
                    OutlinedButton(
                        onClick = { onEvent(ImportEvent.Undo) },
                        enabled = step.undo != UndoState.RUNNING,
                        modifier = Modifier.heightIn(min = TouchTarget).testTag(ImportTags.UNDO),
                    ) { Text(stringResource(R.string.readings_undo)) }
                }
                Button(onClick = back, modifier = Modifier.heightIn(min = TouchTarget).testTag(ImportTags.FINISH)) {
                    Text(stringResource(R.string.import_finish))
                }
            }
        }
    }
}
