package com.pirlruc.medsilo.ui.records.lab

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.domain.lab.Comparator
import com.pirlruc.medsilo.ui.lock.SecureFlagPolicy
import com.pirlruc.medsilo.ui.records.TouchTarget
import com.pirlruc.medsilo.ui.records.currentLocale

/** The unit or comparator chooser open over the review form, if any. FLAG_SECURE stays on its window (ANDROID-SEC-003). */
@Composable
internal fun LabPickerDialog(form: LabReviewForm, onEvent: (LabReviewEvent) -> Unit) {
    val picker = form.picker ?: return
    val row = form.rows.getOrNull(picker.index) ?: return
    val title = when (picker) {
        is LabPicker.Analyte -> return
        is LabPicker.Units -> R.string.lab_row_choose_unit
        is LabPicker.Comparators -> R.string.lab_row_comparator
    }
    AlertDialog(
        onDismissRequest = { onEvent(LabReviewEvent.ClosePicker) },
        modifier = Modifier.testTag(LabTags.PICKER),
        title = { Text(stringResource(title)) },
        text = {
            SecureFlagPolicy.SecureOn()
            if (picker is LabPicker.Units) UnitChoices(picker.index, row, onEvent) else ComparatorChoices(picker.index, onEvent)
        },
        confirmButton = {
            TextButton(onClick = { onEvent(LabReviewEvent.ClosePicker) }, modifier = Modifier.testTag(LabTags.PICKER_CLOSE)) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

/**
 * Choosing a catalogue test for row [picker]. It replaces the form in the same window rather than opening a dialog,
 * so the search field gets the whole screen and FLAG_SECURE needs nothing extra.
 */
@Composable
internal fun AnalytePanel(picker: LabPicker.Analyte, row: LabRowUi, onEvent: (LabReviewEvent) -> Unit) {
    val locale = currentLocale()
    val found = LabText.search(picker.query, row.candidates)
    Column(Modifier.fillMaxSize().testTag(LabTags.PICKER), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(R.string.lab_row_choose_analyte),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics {
                heading()
            },
        )
        OutlinedTextField(
            value = picker.query,
            onValueChange = { onEvent(LabReviewEvent.SetPickerQuery(it)) },
            label = { Text(stringResource(R.string.lab_picker_search)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag(LabTags.PICKER_SEARCH),
        )
        LazyColumn(Modifier.weight(1f)) {
            item {
                Choice(stringResource(R.string.lab_picker_free_text), null, LabTags.PICKER_NONE) {
                    onEvent(LabReviewEvent.PickAnalyte(picker.index, null, ""))
                }
            }
            items(found, key = { it.id }) { analyte ->
                val name = LabText.name(analyte, locale)
                Choice(name, stringResource(LabText.group(analyte.group)), LabTags.option(analyte.id)) {
                    onEvent(LabReviewEvent.PickAnalyte(picker.index, analyte.id, name))
                }
            }
            if (found.isEmpty()) {
                item { Text(stringResource(R.string.lab_picker_no_match), modifier = Modifier.padding(vertical = 12.dp)) }
            }
        }
        OutlinedButton(
            onClick = { onEvent(LabReviewEvent.ClosePicker) },
            modifier = Modifier.fillMaxWidth().heightIn(min = TouchTarget).padding(bottom = 8.dp).testTag(LabTags.PICKER_CLOSE),
        ) { Text(stringResource(R.string.action_cancel)) }
    }
}

@Composable
private fun UnitChoices(index: Int, row: LabRowUi, onEvent: (LabReviewEvent) -> Unit) {
    val units = LabText.units(row.draft.analyteId)
    Column {
        if (units.isEmpty()) Text(stringResource(R.string.lab_picker_no_units))
        units.forEachIndexed { position, unit ->
            Choice(unit, null, LabTags.option("unit_$position")) { onEvent(LabReviewEvent.SetUnit(index, unit)) }
        }
    }
}

@Composable
private fun ComparatorChoices(index: Int, onEvent: (LabReviewEvent) -> Unit) {
    Column {
        Comparator.entries.forEach { comparator ->
            Choice(LabText.comparator(comparator), null, LabTags.option(comparator.name.lowercase())) {
                onEvent(LabReviewEvent.SetComparator(index, comparator))
            }
        }
    }
}

@Composable
private fun Choice(label: String, detail: String?, tag: String, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().heightIn(
            min = TouchTarget,
        ).clickable(role = Role.Button, onClick = onClick).padding(vertical = 8.dp).testTag(tag),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.Start,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}
