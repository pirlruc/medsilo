package com.pirlruc.medsilo.ui.medication

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.domain.medication.MedicationIssue
import com.pirlruc.medsilo.ui.records.LoadingState
import com.pirlruc.medsilo.ui.records.MessageState
import com.pirlruc.medsilo.ui.records.RecordsTopBar
import com.pirlruc.medsilo.ui.records.TouchTarget
import com.pirlruc.medsilo.ui.records.currentLocale

/**
 * Log a dose of an as-needed medicine: today or yesterday, a time that starts at now, and an optional amount that is
 * never filled in for the person. It is a screen, not a dialog, so it keeps the activity's FLAG_SECURE.
 */
@Composable
fun AsNeededLogScreen(state: AsNeededLogUiState, onEvent: (AsNeededLogEvent) -> Unit, onBack: () -> Unit) {
    var picking by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp).verticalScroll(rememberScrollState()).testTag(MedicationTags.PRN_LOG)) {
        RecordsTopBar(stringResource(R.string.med_prn_title), onBack)
        when (state) {
            AsNeededLogUiState.Loading, AsNeededLogUiState.Saved -> LoadingState()
            AsNeededLogUiState.Missing -> MessageState(stringResource(R.string.med_missing), MedicationTags.MISSING)
            AsNeededLogUiState.Closed -> MessageState(stringResource(R.string.med_closed), MedicationTags.CLOSED)
            is AsNeededLogUiState.Open -> Form(state, onEvent) { picking = true }
        }
    }
    if (state is AsNeededLogUiState.Open && picking) {
        MedicationTimeDialog(
            minute = state.form.minute,
            onPick = {
                picking = false
                onEvent(AsNeededLogEvent.SetMinute(it))
            },
            onDismiss = { picking = false },
        )
    }
}

@Composable
private fun Form(state: AsNeededLogUiState.Open, onEvent: (AsNeededLogEvent) -> Unit, onPickTime: () -> Unit) {
    val form = state.form
    val issues = if (form.showIssues) state.issues else emptySet()
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(state.medication.label, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Hint(stringResource(R.string.med_prn_hint))
        state.message?.let { MessageCard(it) { onEvent(AsNeededLogEvent.DismissMessage) } }
        SectionTitle(stringResource(R.string.med_prn_day))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DayChip(DayChoice.TODAY, form.day, R.string.med_today, MedicationTags.PRN_DAY_TODAY, onEvent)
            DayChip(DayChoice.YESTERDAY, form.day, R.string.med_prn_yesterday, MedicationTags.PRN_DAY_YESTERDAY, onEvent)
        }
        OutlinedButton(onClick = onPickTime, modifier = Modifier.heightIn(min = TouchTarget).testTag(MedicationTags.PRN_TIME)) {
            Text(stringResource(R.string.med_prn_time, MedicationText.clock(form.minute, currentLocale())))
        }
        FormField(
            form.amount,
            stringResource(R.string.med_prn_amount, state.medication.doseUnitsText),
            MedicationTags.PRN_AMOUNT,
            MedicationIssue.UNITS_INVALID in issues,
            { onEvent(AsNeededLogEvent.SetAmount(it)) },
            KeyboardType.Decimal,
        )
        Issues(issues)
        if (state.busy) {
            CircularProgressIndicator(Modifier.padding(8.dp).testTag(MedicationTags.SAVING))
        } else {
            Button(
                onClick = { onEvent(AsNeededLogEvent.Save) },
                modifier = Modifier.fillMaxWidth().heightIn(min = TouchTarget).testTag(MedicationTags.PRN_SAVE),
            ) { Text(stringResource(R.string.action_save)) }
        }
        MedicationDisclaimer()
    }
}

@Composable
private fun DayChip(choice: DayChoice, chosen: DayChoice, label: Int, tag: String, onEvent: (AsNeededLogEvent) -> Unit) {
    FilterChip(
        selected = choice == chosen,
        onClick = { onEvent(AsNeededLogEvent.SetDay(choice)) },
        label = { Text(stringResource(label)) },
        modifier = Modifier.heightIn(min = TouchTarget).testTag(tag),
    )
}

@Composable
private fun Issues(issues: Set<MedicationIssue>) {
    if (issues.isEmpty()) return
    Column(Modifier.testTag(MedicationTags.PRN_ISSUES)) {
        MedicationText.asNeededIssues(issues).forEach { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
    }
}
