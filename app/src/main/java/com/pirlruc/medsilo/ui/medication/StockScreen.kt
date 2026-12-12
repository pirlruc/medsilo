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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.domain.medication.Medication
import com.pirlruc.medsilo.domain.medication.RefillEstimate
import com.pirlruc.medsilo.domain.medication.StockEventKind
import com.pirlruc.medsilo.ui.records.ErrorState
import com.pirlruc.medsilo.ui.records.Load
import com.pirlruc.medsilo.ui.records.LoadingState
import com.pirlruc.medsilo.ui.records.MessageState
import com.pirlruc.medsilo.ui.records.RecordsText
import com.pirlruc.medsilo.ui.records.RecordsTopBar
import com.pirlruc.medsilo.ui.records.TouchTarget
import com.pirlruc.medsilo.ui.records.currentLocale

/** Stock entries, the form to add one, and the refill estimate with its disclaimer. */
@Composable
fun StockScreen(state: StockUiState, onEvent: (StockScreenEvent) -> Unit, onBack: () -> Unit) {
    LazyColumn(
        Modifier.fillMaxSize().testTag(MedicationTags.STOCK),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item { RecordsTopBar(stringResource(R.string.med_stock_title), onBack) }
        when (state) {
            StockUiState.Closed -> item { MessageState(stringResource(R.string.med_closed), MedicationTags.CLOSED) }
            is StockUiState.Open -> when (val view = state.view) {
                Load.Loading -> item { LoadingState() }
                Load.Failed -> item { ErrorState(stringResource(R.string.med_stock_failed)) { onEvent(StockScreenEvent.Retry) } }
                is Load.Ready -> ready(view.value, state, onEvent)
            }
        }
    }
}

private fun LazyListScope.ready(view: StockView, state: StockUiState.Open, onEvent: (StockScreenEvent) -> Unit) {
    val medication = view.medication
    if (medication == null) {
        item { MessageState(stringResource(R.string.med_missing), MedicationTags.MISSING) }
        return
    }
    item { Text(medication.label, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis) }
    state.message?.let { message -> item { MessageCard(message) { onEvent(StockScreenEvent.DismissMessage) } } }
    item { EstimateCard(view, medication) }
    item { EntryForm(state, onEvent) }
    if (view.entries.isNotEmpty()) {
        item { SectionTitle(stringResource(R.string.med_stock_entries)) }
        items(view.entries, key = { it.event.id }) { entry -> EntryRow(entry, medication.doseUnitsText) }
    }
}

@Composable
private fun EstimateCard(view: StockView, medication: Medication) {
    val locale = currentLocale()
    Card(Modifier.fillMaxWidth().testTag(MedicationTags.ESTIMATE)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            SectionTitle(stringResource(R.string.med_estimate_title), Modifier.padding(bottom = 4.dp))
            if (view.lastCount != null && view.lastCountDay != null) {
                val amount = stringResource(R.string.med_amount_unit, MedicationText.units(view.lastCount), medication.doseUnitsText)
                Text(
                    stringResource(R.string.med_stock_last_count, amount, RecordsText.day(view.lastCountDay, locale)),
                    modifier = Modifier.testTag(MedicationTags.LAST_COUNT),
                )
            }
            Estimate(view.estimate)
            Hint(stringResource(R.string.med_estimate_disclaimer), Modifier.testTag(MedicationTags.DISCLAIMER))
        }
    }
}

@Composable
private fun Estimate(estimate: RefillEstimate?) {
    val locale = currentLocale()
    val line = when (estimate) {
        is RefillEstimate.Lasts -> {
            Text(
                stringResource(R.string.med_estimate_lasts, RecordsText.day(estimate.runOutDay, locale)),
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(pluralStringResource(R.plurals.med_estimate_days_left, estimate.daysLeft, estimate.daysLeft))
            Text(
                stringResource(R.string.med_estimate_refill, RecordsText.day(estimate.refillDay, locale)),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.testTag(MedicationTags.REFILL_DATE),
            )
            return
        }
        RefillEstimate.BeyondHorizon -> R.string.med_estimate_beyond
        RefillEstimate.EndsBeforeStockRuns -> R.string.med_estimate_ends
        RefillEstimate.NoActiveSchedule -> R.string.med_estimate_no_schedule
        RefillEstimate.AsNeeded -> R.string.med_estimate_as_needed
        RefillEstimate.AlreadyEmpty -> R.string.med_estimate_empty
        RefillEstimate.NoStock, null -> R.string.med_estimate_no_stock
    }
    Text(stringResource(line), style = MaterialTheme.typography.bodyLarge)
}

@Composable
private fun EntryForm(state: StockUiState.Open, onEvent: (StockScreenEvent) -> Unit) {
    val form = state.form
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StockEventKind.entries.forEach { kind ->
                FilterChip(
                    selected = form.kind == kind,
                    onClick = { onEvent(StockScreenEvent.SetKind(kind)) },
                    label = { Text(stringResource(MedicationText.stockKind(kind))) },
                    modifier = Modifier.heightIn(min = TouchTarget).testTag(MedicationTags.stockKind(kind)),
                )
            }
        }
        Hint(stringResource(MedicationText.stockHint(form.kind)))
        val shown = if (form.showIssues) state.issues else emptySet()
        FormField(
            form.amount,
            stringResource(R.string.med_field_amount, state.unitText()),
            MedicationTags.AMOUNT,
            shown.isNotEmpty(),
            { onEvent(StockScreenEvent.SetAmount(it)) },
            KeyboardType.Decimal,
        )
        IssueList(shown)
        if (state.busy) {
            CircularProgressIndicator(Modifier.padding(8.dp).testTag(MedicationTags.SAVING))
        } else {
            Button(
                onClick = { onEvent(StockScreenEvent.Add) },
                modifier = Modifier.fillMaxWidth().heightIn(min = TouchTarget).testTag(MedicationTags.STOCK_SAVE),
            ) { Text(stringResource(R.string.med_stock_save)) }
        }
    }
}

private fun StockUiState.Open.unitText(): String = ((view as? Load.Ready)?.value?.medication?.doseUnitsText).orEmpty()

@Composable
private fun EntryRow(entry: StockEntry, unitText: String) {
    val locale = currentLocale()
    val event = entry.event
    val sign = if (event.kind != StockEventKind.BASELINE && event.units.signum() > 0) "+" else ""
    Row(
        Modifier.fillMaxWidth().heightIn(min = TouchTarget).testTag(MedicationTags.stockRow(event.id)),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(RecordsText.day(entry.day, locale), modifier = Modifier.weight(1f))
        Text(stringResource(MedicationText.stockKind(event.kind)))
        Text(stringResource(R.string.med_amount_unit, sign + MedicationText.units(event.units), unitText))
    }
}
