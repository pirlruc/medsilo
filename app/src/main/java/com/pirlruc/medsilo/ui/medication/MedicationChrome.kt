package com.pirlruc.medsilo.ui.medication

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.data.MedicationSaveResult
import com.pirlruc.medsilo.domain.medication.AsNeededDose
import com.pirlruc.medsilo.domain.medication.MedicationIssue
import com.pirlruc.medsilo.ui.lock.SecureFlagPolicy
import com.pirlruc.medsilo.ui.records.TouchTarget
import java.util.Locale

/** The message a failed write shows; null for a save or a refusal that lists its issues instead. */
internal fun MedicationSaveResult?.failure(): MedicationMessage? = when (this) {
    MedicationSaveResult.Saved, is MedicationSaveResult.Invalid -> null
    MedicationSaveResult.NotFound -> MedicationMessage.NOT_FOUND
    MedicationSaveResult.Locked -> MedicationMessage.LOCKED
    null -> MedicationMessage.FAILED
}

@Composable
internal fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = modifier.padding(top = 12.dp).semantics { heading() })
}

@Composable
internal fun Hint(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.bodySmall, modifier = modifier)
}

/** The informational line every medication screen ends with. */
@Composable
internal fun MedicationDisclaimer(text: String = stringResource(R.string.med_disclaimer)) {
    Text(text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp).testTag(MedicationTags.DISCLAIMER))
}

/** "14:05" or, when an amount was entered, "14:05 · 1 tablets". Never a total, never a comparison. */
@Composable
internal fun doseLine(dose: AsNeededDose, unitsText: String, locale: Locale): String {
    val time = MedicationText.clock(dose.localMinute(), locale)
    val units = dose.units ?: return time
    return stringResource(R.string.med_prn_time_amount, time, MedicationText.units(units), unitsText)
}

@Composable
internal fun MessageCard(message: MedicationMessage, onDismiss: () -> Unit) {
    Card(Modifier.fillMaxWidth().testTag(MedicationTags.MESSAGE)) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(MedicationText.message(message)),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f).padding(vertical = 12.dp),
            )
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = TouchTarget).testTag(MedicationTags.MESSAGE_DISMISS)) {
                Text(stringResource(R.string.action_dismiss))
            }
        }
    }
}

@Composable
internal fun IssueList(issues: Set<MedicationIssue>) {
    if (issues.isEmpty()) return
    Column(Modifier.testTag(MedicationTags.ISSUES)) {
        MedicationText.issues(issues).forEach { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
internal fun FormField(
    value: String,
    label: String,
    tag: String,
    error: Boolean,
    onChange: (String) -> Unit,
    keyboard: KeyboardType = KeyboardType.Text,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        isError = error,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        modifier = Modifier.fillMaxWidth().testTag(tag),
    )
}

/** A labelled switch with an optional hint; the whole row is at least one touch target high. */
@Composable
internal fun SwitchRow(label: String, hint: String?, checked: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = TouchTarget), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            hint?.let { Hint(it) }
        }
        Switch(checked = checked, onCheckedChange = onChange, modifier = Modifier.testTag(tag))
    }
}

/** The time picker dial, 24-hour or 12-hour as the device is set. No text field, so it never needs a keyboard in a dialog. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MedicationTimeDialog(minute: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    val is24Hour = DateFormat.is24HourFormat(LocalContext.current)
    val picker = rememberTimePickerState(initialHour = minute / 60, initialMinute = minute % 60, is24Hour = is24Hour)
    AlertDialog(
        onDismissRequest = onDismiss,
        // A dialog is its own window and does not inherit the app root's resource-id setting (CUI-A11Y-001).
        modifier = Modifier.semantics { testTagsAsResourceId = true }.testTag(MedicationTags.TIME_DIALOG),
        confirmButton = {
            TextButton(onClick = { onPick(picker.hour * 60 + picker.minute) }, modifier = Modifier.testTag(MedicationTags.TIME_OK)) {
                Text(stringResource(R.string.action_ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag(MedicationTags.TIME_CANCEL)) {
                Text(stringResource(R.string.action_cancel))
            }
        },
        text = {
            SecureFlagPolicy.SecureOn()
            TimePicker(state = picker)
        },
    )
}
