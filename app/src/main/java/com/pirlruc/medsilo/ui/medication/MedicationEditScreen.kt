package com.pirlruc.medsilo.ui.medication

import androidx.compose.foundation.clickable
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
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.domain.medication.DoseSchedule
import com.pirlruc.medsilo.domain.medication.MedicationIssue
import com.pirlruc.medsilo.domain.medication.SchedulePattern
import com.pirlruc.medsilo.ui.records.ConfirmDialog
import com.pirlruc.medsilo.ui.records.LoadingState
import com.pirlruc.medsilo.ui.records.MessageState
import com.pirlruc.medsilo.ui.records.RecordsText
import com.pirlruc.medsilo.ui.records.RecordsTopBar
import com.pirlruc.medsilo.ui.records.TouchTarget
import com.pirlruc.medsilo.ui.records.currentLocale

/** Add or edit one medicine; an existing one also lists its schedules and leads to stock and history. */
@Composable
fun MedicationEditScreen(
    state: MedicationEditUiState,
    isNew: Boolean,
    onEvent: (MedicationEditEvent) -> Unit,
    navigation: MedicationEditNavigation,
) {
    val title = stringResource(if (isNew) R.string.med_add_title else R.string.med_edit_title)
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp).verticalScroll(rememberScrollState()).testTag(MedicationTags.EDIT)) {
        RecordsTopBar(title, navigation.back)
        when (state) {
            MedicationEditUiState.Loading, is MedicationEditUiState.Saved, MedicationEditUiState.Deleted -> LoadingState()
            MedicationEditUiState.Missing -> MessageState(stringResource(R.string.med_missing), MedicationTags.MISSING)
            MedicationEditUiState.Closed -> MessageState(stringResource(R.string.med_closed), MedicationTags.CLOSED)
            is MedicationEditUiState.Editing -> Editing(state, onEvent, navigation)
        }
    }
    if (state is MedicationEditUiState.Editing && state.confirmDelete) {
        ConfirmDialog(
            title = stringResource(R.string.med_delete_title),
            body = stringResource(R.string.med_delete_body),
            confirm = stringResource(R.string.med_delete_confirm),
            onConfirm = { onEvent(MedicationEditEvent.ConfirmDelete) },
            onDismiss = { onEvent(MedicationEditEvent.DismissDelete) },
        )
    }
}

@Composable
private fun Editing(state: MedicationEditUiState.Editing, onEvent: (MedicationEditEvent) -> Unit, navigation: MedicationEditNavigation) {
    val form = state.form
    val shown = if (form.showIssues) state.issues else emptySet()
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        state.message?.let { MessageCard(it) { onEvent(MedicationEditEvent.DismissMessage) } }
        Fields(form, shown, onEvent)
        IssueList(shown)
        if (state.busy) {
            CircularProgressIndicator(Modifier.padding(8.dp).testTag(MedicationTags.SAVING))
        } else {
            Button(
                onClick = { onEvent(MedicationEditEvent.Save) },
                modifier = Modifier.fillMaxWidth().heightIn(min = TouchTarget).testTag(MedicationTags.SAVE),
            ) { Text(stringResource(R.string.action_save)) }
        }
        if (!form.isNew) Existing(state, onEvent, navigation)
        MedicationDisclaimer()
    }
}

@Composable
private fun Fields(form: MedicationForm, issues: Set<MedicationIssue>, onEvent: (MedicationEditEvent) -> Unit) {
    FormField(form.label, stringResource(R.string.med_field_label), MedicationTags.LABEL, MedicationIssue.LABEL_INVALID in issues, {
        onEvent(MedicationEditEvent.SetLabel(it))
    })
    FormField(form.unitText, stringResource(R.string.med_field_unit), MedicationTags.UNIT, MedicationIssue.UNIT_TEXT_INVALID in issues, {
        onEvent(MedicationEditEvent.SetUnit(it))
    })
    SwitchRow(
        stringResource(R.string.med_field_as_needed),
        stringResource(R.string.med_as_needed_hint),
        form.asNeeded,
        MedicationTags.AS_NEEDED,
    ) { onEvent(MedicationEditEvent.SetAsNeeded(it)) }
    if (!form.asNeeded) {
        FormField(
            form.leadDays,
            stringResource(R.string.med_field_lead),
            MedicationTags.LEAD,
            MedicationIssue.LEAD_DAYS_OUT_OF_RANGE in issues,
            { onEvent(MedicationEditEvent.SetLeadDays(it)) },
            KeyboardType.Number,
        )
        Hint(stringResource(R.string.med_lead_hint))
        SwitchRow(
            stringResource(R.string.med_field_reminders),
            stringResource(R.string.med_reminders_hint),
            form.remindersEnabled,
            MedicationTags.REMINDERS,
        ) { onEvent(MedicationEditEvent.SetReminders(it)) }
    }
    if (!form.isNew) {
        SwitchRow(
            stringResource(R.string.med_field_archived),
            stringResource(R.string.med_archived_hint),
            form.archived,
            MedicationTags.ARCHIVED,
        ) { onEvent(MedicationEditEvent.SetArchived(it)) }
    }
}

@Composable
private fun Existing(state: MedicationEditUiState.Editing, onEvent: (MedicationEditEvent) -> Unit, navigation: MedicationEditNavigation) {
    if (!state.form.asNeeded) {
        SectionTitle(stringResource(R.string.med_schedules))
        if (state.schedules.isEmpty()) Text(stringResource(R.string.med_schedules_empty))
        state.schedules.forEach { schedule -> ScheduleCard(schedule, state.form.unitText) { navigation.schedule(schedule.id) } }
        OutlinedButton(
            onClick = { navigation.schedule(null) },
            modifier = Modifier.heightIn(min = TouchTarget).testTag(MedicationTags.SCHEDULE_ADD),
        ) { Text(stringResource(R.string.med_schedule_add)) }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (state.form.asNeeded) {
            Button(onClick = navigation.logDose, modifier = Modifier.heightIn(min = TouchTarget).testTag(MedicationTags.PRN_LOG_OPEN)) {
                Text(stringResource(R.string.med_prn_log))
            }
        }
        OutlinedButton(onClick = navigation.stock, modifier = Modifier.heightIn(min = TouchTarget).testTag(MedicationTags.STOCK_OPEN)) {
            Text(stringResource(R.string.med_stock_open))
        }
        OutlinedButton(onClick = navigation.history, modifier = Modifier.heightIn(min = TouchTarget).testTag(MedicationTags.HISTORY_OPEN)) {
            Text(stringResource(R.string.med_history_open))
        }
    }
    TextButton(
        onClick = { onEvent(MedicationEditEvent.AskDelete) },
        enabled = !state.busy,
        modifier = Modifier.heightIn(min = TouchTarget).testTag(MedicationTags.DELETE),
    ) { Text(stringResource(R.string.med_delete), color = MaterialTheme.colorScheme.error) }
}

/** One schedule: days, times, dose size and dates. Tapping it opens the schedule editor. */
@Composable
private fun ScheduleCard(schedule: DoseSchedule, unitText: String, onOpen: () -> Unit) {
    val locale = currentLocale()
    Card(Modifier.fillMaxWidth().heightIn(min = TouchTarget).clickable(onClick = onOpen).testTag(MedicationTags.schedule(schedule.id))) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(patternText(schedule.pattern), style = MaterialTheme.typography.titleSmall)
            Text(schedule.timesMinutes.joinToString { MedicationText.clock(it, locale) })
            Text(stringResource(R.string.med_amount_unit, MedicationText.units(schedule.doseUnits), unitText))
            val start = RecordsText.day(schedule.startDay, locale)
            val dates = schedule.endDay?.let { stringResource(R.string.med_schedule_range, start, RecordsText.day(it, locale)) }
                ?: stringResource(R.string.med_schedule_from, start)
            Text(dates, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun patternText(pattern: SchedulePattern): String = when (pattern) {
    SchedulePattern.Daily -> stringResource(R.string.med_pattern_daily)
    is SchedulePattern.Weekdays -> {
        val locale = currentLocale()
        pattern.days.sorted().joinToString { MedicationText.weekday(it, locale) }
    }
    is SchedulePattern.EveryNDays -> pluralStringResource(R.plurals.med_every_n_days, pattern.n, pattern.n)
}
