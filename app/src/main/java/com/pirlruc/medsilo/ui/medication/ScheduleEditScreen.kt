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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.domain.medication.MedicationIssue
import com.pirlruc.medsilo.domain.medication.MedicationValidator
import com.pirlruc.medsilo.ui.records.ConfirmDialog
import com.pirlruc.medsilo.ui.records.DayButton
import com.pirlruc.medsilo.ui.records.DayPickerDialog
import com.pirlruc.medsilo.ui.records.LoadingState
import com.pirlruc.medsilo.ui.records.MessageState
import com.pirlruc.medsilo.ui.records.RecordsText
import com.pirlruc.medsilo.ui.records.RecordsTopBar
import com.pirlruc.medsilo.ui.records.TouchTarget
import com.pirlruc.medsilo.ui.records.currentLocale
import java.time.DayOfWeek

/** Which picker is open over the schedule form. */
private enum class SchedulePicker { START, END, TIME }

/** Days, times of day, start and end, and dose size of one schedule. "Remove" ends it; nothing is hard-deleted. */
@Composable
fun ScheduleEditScreen(state: ScheduleEditUiState, isNew: Boolean, onEvent: (ScheduleEditEvent) -> Unit, onBack: () -> Unit) {
    var picker by rememberSaveable { mutableStateOf<SchedulePicker?>(null) }
    val title = stringResource(if (isNew) R.string.med_schedule_add_title else R.string.med_schedule_edit_title)
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp).verticalScroll(rememberScrollState()).testTag(MedicationTags.SCHEDULE)) {
        RecordsTopBar(title, onBack)
        when (state) {
            ScheduleEditUiState.Loading, ScheduleEditUiState.Saved -> LoadingState()
            ScheduleEditUiState.Missing -> MessageState(stringResource(R.string.med_schedule_missing), MedicationTags.MISSING)
            ScheduleEditUiState.Closed -> MessageState(stringResource(R.string.med_closed), MedicationTags.CLOSED)
            is ScheduleEditUiState.Editing -> Editing(state, onEvent) { picker = it }
        }
    }
    if (state is ScheduleEditUiState.Editing) {
        Picker(picker, state.form, onEvent) { picker = null }
        if (state.confirmRemove) RemoveDialog(state, onEvent)
    }
}

@Composable
private fun Editing(state: ScheduleEditUiState.Editing, onEvent: (ScheduleEditEvent) -> Unit, onPick: (SchedulePicker) -> Unit) {
    val form = state.form
    val issues = if (form.showIssues) state.issues else emptySet()
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        state.message?.let { MessageCard(it) { onEvent(ScheduleEditEvent.DismissMessage) } }
        Pattern(form, issues, onEvent)
        Times(form, onEvent) { onPick(SchedulePicker.TIME) }
        Dates(form, onPick)
        FormField(
            form.dose,
            stringResource(R.string.med_field_dose),
            MedicationTags.DOSE,
            MedicationIssue.DOSE_UNITS_INVALID in issues,
            { onEvent(ScheduleEditEvent.SetDose(it)) },
            KeyboardType.Decimal,
        )
        Hint(stringResource(R.string.med_dose_hint))
        IssueList(issues)
        if (state.busy) {
            CircularProgressIndicator(Modifier.padding(8.dp).testTag(MedicationTags.SAVING))
        } else {
            Button(
                onClick = { onEvent(ScheduleEditEvent.Save) },
                modifier = Modifier.fillMaxWidth().heightIn(min = TouchTarget).testTag(MedicationTags.SCHEDULE_SAVE),
            ) { Text(stringResource(R.string.action_save)) }
        }
        if (!form.isNew) {
            TextButton(
                onClick = { onEvent(ScheduleEditEvent.AskRemove) },
                enabled = !state.busy,
                modifier = Modifier.heightIn(min = TouchTarget).testTag(MedicationTags.SCHEDULE_REMOVE),
            ) { Text(stringResource(R.string.med_schedule_remove), color = MaterialTheme.colorScheme.error) }
        }
    }
}

@Composable
private fun Pattern(form: ScheduleForm, issues: Set<MedicationIssue>, onEvent: (ScheduleEditEvent) -> Unit) {
    SectionTitle(stringResource(R.string.med_pattern))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PatternKind.entries.forEach { kind ->
            FilterChip(
                selected = form.kind == kind,
                onClick = { onEvent(ScheduleEditEvent.SetKind(kind)) },
                label = { Text(stringResource(MedicationText.pattern(kind))) },
                modifier = Modifier.heightIn(min = TouchTarget).testTag(MedicationTags.pattern(kind)),
            )
        }
    }
    when (form.kind) {
        PatternKind.DAILY -> Unit
        PatternKind.WEEKDAYS -> Weekdays(form.weekdays, onEvent)
        PatternKind.EVERY_N -> {
            FormField(
                form.everyN,
                stringResource(R.string.med_field_every_n),
                MedicationTags.EVERY_N,
                MedicationIssue.PATTERN_INVALID in issues,
                { onEvent(ScheduleEditEvent.SetEveryN(it)) },
                KeyboardType.Number,
            )
            Hint(stringResource(R.string.med_every_n_hint))
        }
    }
}

@Composable
private fun Weekdays(selected: Set<DayOfWeek>, onEvent: (ScheduleEditEvent) -> Unit) {
    val locale = currentLocale()
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DayOfWeek.entries.forEach { day ->
            FilterChip(
                selected = day in selected,
                onClick = { onEvent(ScheduleEditEvent.ToggleDay(day)) },
                label = { Text(MedicationText.weekday(day, locale)) },
                modifier = Modifier.heightIn(min = TouchTarget).testTag(MedicationTags.weekday(day)),
            )
        }
    }
}

@Composable
private fun Times(form: ScheduleForm, onEvent: (ScheduleEditEvent) -> Unit, onAdd: () -> Unit) {
    val locale = currentLocale()
    SectionTitle(stringResource(R.string.med_times))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        form.times.forEach { minute ->
            val time = MedicationText.clock(minute, locale)
            InputChip(
                selected = false,
                onClick = { onEvent(ScheduleEditEvent.RemoveTime(minute)) },
                label = { Text(time) },
                trailingIcon = { Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.med_time_remove, time)) },
                modifier = Modifier.heightIn(min = TouchTarget).testTag(MedicationTags.time(minute)),
            )
        }
    }
    if (form.times.size < MedicationValidator.MAX_TIMES) {
        OutlinedButton(onClick = onAdd, modifier = Modifier.heightIn(min = TouchTarget).testTag(MedicationTags.TIME_ADD)) {
            Text(stringResource(R.string.med_time_add))
        }
    }
}

@Composable
private fun Dates(form: ScheduleForm, onPick: (SchedulePicker) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        DayButton(stringResource(R.string.med_field_start), form.startDay, "", MedicationTags.START, { onPick(SchedulePicker.START) })
        DayButton(
            stringResource(R.string.med_field_end),
            form.endDay,
            stringResource(R.string.med_no_end),
            MedicationTags.END,
            { onPick(SchedulePicker.END) },
        )
    }
}

@Composable
private fun Picker(picker: SchedulePicker?, form: ScheduleForm, onEvent: (ScheduleEditEvent) -> Unit, close: () -> Unit) {
    when (picker) {
        SchedulePicker.START -> DayPickerDialog(form.startDay, { onEvent(ScheduleEditEvent.SetStart(it)).also { close() } }, null, close)
        SchedulePicker.END -> DayPickerDialog(
            form.endDay,
            { onEvent(ScheduleEditEvent.SetEnd(it)).also { close() } },
            { onEvent(ScheduleEditEvent.SetEnd(null)).also { close() } },
            close,
        )
        SchedulePicker.TIME -> MedicationTimeDialog(
            form.times.lastOrNull() ?: ScheduleForms.DEFAULT_MINUTE,
            { onEvent(ScheduleEditEvent.AddTime(it)).also { close() } },
            close,
        )
        null -> Unit
    }
}

@Composable
private fun RemoveDialog(state: ScheduleEditUiState.Editing, onEvent: (ScheduleEditEvent) -> Unit) {
    val end = RecordsText.day(ScheduleForms.removeEnd(state.form, state.today), currentLocale())
    ConfirmDialog(
        title = stringResource(R.string.med_schedule_remove_title),
        body = stringResource(R.string.med_schedule_remove_body, end),
        confirm = stringResource(R.string.med_schedule_remove_confirm),
        onConfirm = { onEvent(ScheduleEditEvent.ConfirmRemove) },
        onDismiss = { onEvent(ScheduleEditEvent.DismissRemove) },
    )
}
