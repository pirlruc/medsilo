package com.pirlruc.medsilo.ui.readings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.domain.reading.GlucoseContext
import com.pirlruc.medsilo.domain.reading.GlucoseUnit
import com.pirlruc.medsilo.domain.reading.ReadingIssue
import com.pirlruc.medsilo.domain.reading.ReadingKind
import com.pirlruc.medsilo.ui.lock.SecureFlagPolicy
import com.pirlruc.medsilo.ui.records.DayButton
import com.pirlruc.medsilo.ui.records.DayPickerDialog
import com.pirlruc.medsilo.ui.records.LoadingState
import com.pirlruc.medsilo.ui.records.MessageState
import com.pirlruc.medsilo.ui.records.RecordsTopBar
import com.pirlruc.medsilo.ui.records.TouchTarget
import com.pirlruc.medsilo.ui.records.currentLocale
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** Which picker is open over the form. */
private enum class EditPicker { DATE, TIME }

/** Values that issue belongs under; the rest are listed under the time. */
private val VALUE_ISSUES = setOf(ReadingIssue.VALUE_INVALID, ReadingIssue.VALUE_IMPLAUSIBLE, ReadingIssue.UNIT_UNKNOWN)
private val VALUE2_ISSUES = setOf(ReadingIssue.VALUE2_INVALID, ReadingIssue.DIASTOLIC_NOT_BELOW_SYSTOLIC)

/** Add or edit one reading by hand. Date and time come from pickers; values are typed in-window. */
@Composable
fun ReadingEditScreen(
    state: ReadingEditUiState,
    kind: ReadingKind,
    editing: Boolean,
    onEvent: (ReadingEditEvent) -> Unit,
    onBack: () -> Unit,
) {
    var picker by rememberSaveable { mutableStateOf<EditPicker?>(null) }
    val title =
        stringResource(if (editing) R.string.reading_edit_title else R.string.reading_add_title, stringResource(ReadingsText.kind(kind)))
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp).verticalScroll(rememberScrollState()).testTag(ReadingsTags.EDIT_SCREEN)) {
        RecordsTopBar(title, onBack)
        when (state) {
            ReadingEditUiState.Loading, ReadingEditUiState.Saved -> LoadingState()
            ReadingEditUiState.Missing -> MessageState(stringResource(R.string.reading_edit_missing), ReadingsTags.EDIT_MISSING)
            ReadingEditUiState.Closed -> MessageState(stringResource(R.string.readings_closed), ReadingsTags.CLOSED)
            is ReadingEditUiState.Editing -> Form(state.form, shown(state), state.message, onEvent) { picker = it }
            is ReadingEditUiState.Saving -> {
                Form(state.form, emptySet(), null, {}, {})
                CircularProgressIndicator(Modifier.padding(16.dp).testTag(ReadingsTags.EDIT_SAVING))
            }
        }
    }
    val form = (state as? ReadingEditUiState.Editing)?.form
    if (form != null) Picker(picker, form, onEvent) { picker = null }
}

/** [minute] of the day as the locale's short time. */
private fun clockText(minute: Int, locale: Locale): String =
    DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale).format(LocalTime.ofSecondOfDay(minute * 60L))

/** The issues to show: none until the first Save. */
private fun shown(state: ReadingEditUiState.Editing): Set<ReadingIssue> = if (state.form.showIssues) state.issues else emptySet()

@Composable
private fun Picker(picker: EditPicker?, form: ReadingForm, onEvent: (ReadingEditEvent) -> Unit, close: () -> Unit) {
    when (picker) {
        EditPicker.DATE -> DayPickerDialog(form.epochDay, { onEvent(ReadingEditEvent.SetDate(it)).also { close() } }, null, close)
        EditPicker.TIME -> TimeDialog(form.minute, { onEvent(ReadingEditEvent.SetTime(it)).also { close() } }, close)
        null -> Unit
    }
}

@Composable
private fun Form(
    form: ReadingForm,
    issues: Set<ReadingIssue>,
    message: EditMessage?,
    onEvent: (ReadingEditEvent) -> Unit,
    onPick: (EditPicker) -> Unit,
) {
    val locale = currentLocale()
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        message?.let { Message(it, onEvent) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            DayButton(stringResource(R.string.field_date), form.epochDay, "", ReadingsTags.EDIT_DATE, { onPick(EditPicker.DATE) })
            OutlinedButton(
                onClick = { onPick(EditPicker.TIME) },
                modifier = Modifier.heightIn(min = TouchTarget).testTag(ReadingsTags.EDIT_TIME),
            ) {
                Icon(Icons.Filled.Schedule, contentDescription = null)
                val time = clockText(form.minute, locale)
                Text(
                    stringResource(R.string.label_value, stringResource(R.string.reading_time), time),
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
        val valueError = issues.any { it in VALUE_ISSUES }
        val value2Error = issues.any { it in VALUE2_ISSUES }
        ValueField(form.value, valueLabel(form), ReadingsTags.EDIT_VALUE, valueError) { onEvent(ReadingEditEvent.SetValue(it)) }
        if (form.kind == ReadingKind.BLOOD_PRESSURE) {
            val label = stringResource(R.string.reading_diastolic, form.unit)
            ValueField(form.value2, label, ReadingsTags.EDIT_VALUE2, value2Error) { onEvent(ReadingEditEvent.SetValue2(it)) }
        }
        if (form.kind == ReadingKind.GLUCOSE) GlucoseChoices(form, onEvent)
        if (issues.isNotEmpty()) Issues(issues)
        Button(
            onClick = { onEvent(ReadingEditEvent.Save) },
            modifier = Modifier.fillMaxWidth().heightIn(min = TouchTarget).testTag(ReadingsTags.EDIT_SAVE),
        ) { Text(stringResource(R.string.action_save)) }
    }
}

@Composable
private fun valueLabel(form: ReadingForm): String = when (form.kind) {
    ReadingKind.GLUCOSE -> stringResource(R.string.reading_value, form.unit)
    ReadingKind.BLOOD_PRESSURE -> stringResource(R.string.reading_systolic, form.unit)
    ReadingKind.WEIGHT -> stringResource(R.string.reading_value, form.unit)
}

@Composable
private fun ValueField(value: String, label: String, tag: String, error: Boolean, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        isError = error,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier.fillMaxWidth().testTag(tag),
    )
}

@Composable
private fun GlucoseChoices(form: ReadingForm, onEvent: (ReadingEditEvent) -> Unit) {
    Text(stringResource(R.string.readings_settings_unit), style = MaterialTheme.typography.labelLarge)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        GlucoseUnit.entries.forEach { unit ->
            FilterChip(
                selected = form.unit == unit.symbol,
                onClick = { onEvent(ReadingEditEvent.SetUnit(unit.symbol)) },
                label = { Text(unit.symbol) },
                modifier = Modifier.heightIn(min = TouchTarget).testTag(ReadingsTags.unit(unit)),
            )
        }
    }
    Text(stringResource(R.string.reading_context), style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        GlucoseContext.entries.forEach { context ->
            FilterChip(
                selected = form.context == context,
                onClick = { onEvent(ReadingEditEvent.SetContext(context)) },
                label = { Text(stringResource(ReadingsText.context(context))) },
                modifier = Modifier.heightIn(min = TouchTarget).testTag(ReadingsTags.context(context)),
            )
        }
    }
}

@Composable
private fun Issues(issues: Set<ReadingIssue>) {
    Column(Modifier.testTag(ReadingsTags.EDIT_ISSUES)) {
        ReadingIssue.entries.filter { it in issues }.map(ReadingsText::issue).distinct().forEach {
            Text(stringResource(it), color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun Message(message: EditMessage, onEvent: (ReadingEditEvent) -> Unit) {
    val text = when (message) {
        EditMessage.NOT_FOUND -> R.string.reading_edit_not_found
        EditMessage.LOCKED -> R.string.reading_edit_locked
        EditMessage.FAILED -> R.string.reading_edit_failed
    }
    Row(Modifier.fillMaxWidth().testTag(ReadingsTags.EDIT_MESSAGE)) {
        Text(stringResource(text), color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))
        TextButton(onClick = { onEvent(ReadingEditEvent.DismissMessage) }, modifier = Modifier.testTag(ReadingsTags.EDIT_DISMISS)) {
            Text(stringResource(R.string.action_dismiss))
        }
    }
}

/** The platform-style time picker dial: no text field, so it never needs a keyboard inside a dialog. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeDialog(minute: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    val picker = rememberTimePickerState(initialHour = minute / 60, initialMinute = minute % 60, is24Hour = true)
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.semantics { testTagsAsResourceId = true }.testTag(ReadingsTags.TIME_DIALOG),
        confirmButton = {
            TextButton(onClick = { onPick(picker.hour * 60 + picker.minute) }, modifier = Modifier.testTag(ReadingsTags.TIME_OK)) {
                Text(stringResource(R.string.action_ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag(ReadingsTags.TIME_CANCEL)) {
                Text(stringResource(R.string.action_cancel))
            }
        },
        text = {
            SecureFlagPolicy.SecureOn()
            TimePicker(state = picker)
        },
    )
}
