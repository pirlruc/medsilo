package com.pirlruc.medsilo.ui.records

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.domain.record.RecordIssue
import com.pirlruc.medsilo.domain.record.RecordType

/** Which date the picker is editing. */
private enum class EditDay { DATE, END }

private val TITLE_ISSUES = setOf(RecordIssue.TITLE_EMPTY, RecordIssue.TITLE_TOO_LONG)

@Composable
fun RecordEditScreen(state: RecordEditUiState, isNew: Boolean, onEvent: (RecordEditEvent) -> Unit, onBack: () -> Unit) {
    var picking by rememberSaveable { mutableStateOf<EditDay?>(null) }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        RecordsTopBar(stringResource(if (isNew) R.string.edit_title_new else R.string.edit_title_edit), onBack) {
            if (!state.loading && !state.missing) {
                Button(
                    onClick = { onEvent(RecordEditEvent.Save) },
                    enabled = !state.saving,
                    modifier = Modifier.heightIn(min = TouchTarget).testTag(RecordsTags.SAVE),
                ) { Text(stringResource(R.string.action_save)) }
            }
        }
        when {
            state.loading -> LoadingState()
            state.missing -> MessageState(stringResource(R.string.record_missing), RecordsTags.MISSING)
            else -> Form(state, onEvent, onPick = { picking = it })
        }
    }
    picking?.let { day -> EditDayPicker(day, state.form, onEvent) { picking = null } }
}

@Composable
private fun EditDayPicker(day: EditDay, form: RecordForm, onEvent: (RecordEditEvent) -> Unit, close: () -> Unit) {
    if (day == EditDay.DATE) {
        DayPickerDialog(form.dateEpochDay, onPick = {
            onEvent(RecordEditEvent.SetDate(it))
            close()
        }, onClear = null, onDismiss = close)
    } else {
        DayPickerDialog(form.endEpochDay ?: form.dateEpochDay, onPick = {
            onEvent(RecordEditEvent.SetEnd(it))
            close()
        }, onClear = {
            onEvent(RecordEditEvent.SetEnd(null))
            close()
        }, onDismiss = close)
    }
}

@Composable
private fun Form(state: RecordEditUiState, onEvent: (RecordEditEvent) -> Unit, onPick: (EditDay) -> Unit) {
    val form = state.form
    val issues = state.issues
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp).testTag(RecordsTags.FORM),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (state.failed) SaveFailed(onEvent)
        if (state.unlinkedId != null) Unlinked(onEvent)
        Issues(issues)
        TypeSelector(form.type, onEvent)
        OutlinedTextField(
            value = form.title,
            onValueChange = { onEvent(RecordEditEvent.SetText(FormField.TITLE, it)) },
            label = { Text(stringResource(R.string.field_title)) },
            isError = issues.any { it in TITLE_ISSUES },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag(RecordsTags.field(FormField.TITLE)),
        )
        DayButton(stringResource(R.string.field_date), form.dateEpochDay, "", RecordsTags.DATE, {
            onPick(EditDay.DATE)
        }, Modifier.fillMaxWidth())
        if (form.type == RecordType.SICK_LEAVE) {
            DayButton(
                stringResource(R.string.field_end),
                form.endEpochDay,
                stringResource(R.string.records_any_date),
                RecordsTags.END,
                { onPick(EditDay.END) },
                Modifier.fillMaxWidth(),
            )
        }
        FormText(FormField.PROVIDER, R.string.field_provider, form, onEvent)
        TypeFields(form, onEvent)
        FormText(FormField.NOTES, R.string.field_notes, form, onEvent, singleLine = false)
        TagsEditor(state, onEvent)
    }
}

/** "Record this visit" saved the record but could not link it (the appointment was deleted or already has one). */
@Composable
private fun Unlinked(onEvent: (RecordEditEvent) -> Unit) {
    Row(Modifier.fillMaxWidth().testTag(RecordsTags.UNLINKED), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.record_visit_unlinked), modifier = Modifier.weight(1f))
        TextButton(onClick = { onEvent(RecordEditEvent.AcknowledgeUnlinked) }, modifier = Modifier.testTag(RecordsTags.UNLINKED_OK)) {
            Text(stringResource(R.string.action_ok))
        }
    }
}

@Composable
private fun SaveFailed(onEvent: (RecordEditEvent) -> Unit) {
    Row(Modifier.fillMaxWidth().testTag(RecordsTags.SAVE_FAILED), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.edit_save_failed), color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))
        IconButton(onClick = { onEvent(RecordEditEvent.DismissError) }, modifier = Modifier.testTag(RecordsTags.SAVE_FAILED_DISMISS)) {
            Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.action_dismiss))
        }
    }
}

@Composable
private fun Issues(issues: Set<RecordIssue>) {
    if (issues.isEmpty()) return
    Column(Modifier.testTag(RecordsTags.ISSUES), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        issues.sortedBy { it.ordinal }.forEach { issue ->
            val text = RecordsText.issue(issue)
            Text(
                if (text.arg == null) stringResource(text.id) else stringResource(text.id, text.arg),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun TypeSelector(selected: RecordType, onEvent: (RecordEditEvent) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.field_type), style = MaterialTheme.typography.labelLarge)
        Row(
            Modifier.horizontalScroll(rememberScrollState()).testTag(RecordsTags.TYPE),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RecordType.entries.forEach { type ->
                FilterChip(
                    selected = type == selected,
                    onClick = { onEvent(RecordEditEvent.SetType(type)) },
                    label = { Text(stringResource(RecordsText.type(type))) },
                    modifier = Modifier.heightIn(min = TouchTarget).testTag(RecordsTags.typeOption(type)),
                )
            }
        }
    }
}

@Composable
private fun TypeFields(form: RecordForm, onEvent: (RecordEditEvent) -> Unit) {
    when (form.type) {
        RecordType.CONSULTATION -> {
            FormText(FormField.SPECIALTY, R.string.field_specialty, form, onEvent)
            FormText(FormField.CLINICIAN, R.string.field_clinician, form, onEvent)
        }
        RecordType.EXAM -> FormText(FormField.EXAM_KIND, R.string.field_exam_kind, form, onEvent)
        RecordType.VACCINE -> {
            FormText(FormField.DOSE, R.string.field_dose, form, onEvent)
            FormText(FormField.LOT, R.string.field_lot, form, onEvent)
        }
        RecordType.SICK_LEAVE, RecordType.LAB_PANEL, RecordType.OTHER -> Unit
    }
}

@Composable
private fun FormText(field: FormField, label: Int, form: RecordForm, onEvent: (RecordEditEvent) -> Unit, singleLine: Boolean = true) {
    OutlinedTextField(
        value = form[field],
        onValueChange = { onEvent(RecordEditEvent.SetText(field, it)) },
        label = { Text(stringResource(label)) },
        singleLine = singleLine,
        minLines = if (singleLine) 1 else 3,
        modifier = Modifier.fillMaxWidth().testTag(RecordsTags.field(field)),
    )
}

@Composable
private fun TagsEditor(state: RecordEditUiState, onEvent: (RecordEditEvent) -> Unit) {
    val form = state.form
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.field_tags), style = MaterialTheme.typography.labelLarge)
        ChipRow {
            form.tags.forEachIndexed { index, tag ->
                InputChip(
                    selected = false,
                    onClick = { onEvent(RecordEditEvent.RemoveTag(tag)) },
                    label = { Text(tag) },
                    trailingIcon = { Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.field_remove_tag, tag)) },
                    modifier = Modifier.heightIn(min = TouchTarget).testTag(RecordsTags.tag(index)),
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = form[FormField.TAG_INPUT],
                onValueChange = { onEvent(RecordEditEvent.SetText(FormField.TAG_INPUT, it)) },
                label = { Text(stringResource(R.string.field_new_tag)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onEvent(RecordEditEvent.AddTag) }),
                modifier = Modifier.weight(1f).testTag(RecordsTags.field(FormField.TAG_INPUT)),
            )
            IconButton(onClick = { onEvent(RecordEditEvent.AddTag) }, modifier = Modifier.testTag(RecordsTags.ADD_TAG)) {
                Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.field_add_tag))
            }
        }
        ChipRow {
            state.suggestions.forEachIndexed { index, tag ->
                AssistChip(
                    onClick = { onEvent(RecordEditEvent.AddSuggested(tag)) },
                    label = { Text(tag) },
                    modifier = Modifier.heightIn(min = TouchTarget).testTag(RecordsTags.suggestion(index)),
                )
            }
        }
    }
}

@Composable
private fun ChipRow(content: @Composable () -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}
