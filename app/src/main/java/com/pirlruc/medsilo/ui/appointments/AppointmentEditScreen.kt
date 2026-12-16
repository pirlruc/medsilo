package com.pirlruc.medsilo.ui.appointments

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.domain.appointment.AppointmentIssue
import com.pirlruc.medsilo.domain.appointment.EventLabels
import com.pirlruc.medsilo.domain.appointment.ReminderChoice
import com.pirlruc.medsilo.ui.lock.SecureFlagPolicy
import com.pirlruc.medsilo.ui.medication.SwitchRow
import com.pirlruc.medsilo.ui.records.DayButton
import com.pirlruc.medsilo.ui.records.DayPickerDialog
import com.pirlruc.medsilo.ui.records.LoadingState
import com.pirlruc.medsilo.ui.records.MessageState
import com.pirlruc.medsilo.ui.records.RecordsTopBar
import com.pirlruc.medsilo.ui.records.TouchTarget
import com.pirlruc.medsilo.ui.records.currentLocale

/** Which picker the form has open. Only this choice is saved across rotation, never the typed text. */
private enum class Picking { DATE, TIME }

/** Add or edit one appointment. */
@Composable
fun AppointmentEditScreen(state: AppointmentEditUiState, isNew: Boolean, onEvent: (AppointmentEditEvent) -> Unit, onBack: () -> Unit) {
    var picking by rememberSaveable { mutableStateOf<Picking?>(null) }
    val title = stringResource(if (isNew) R.string.appt_new_title else R.string.appt_edit_title)
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp).verticalScroll(rememberScrollState()).testTag(AppointmentTags.FORM)) {
        RecordsTopBar(title, onBack)
        when (state) {
            AppointmentEditUiState.Loading, is AppointmentEditUiState.Saved, is AppointmentEditUiState.CalendarCheck -> LoadingState()
            AppointmentEditUiState.Missing -> MessageState(stringResource(R.string.appt_missing), AppointmentTags.MISSING)
            AppointmentEditUiState.Closed -> MessageState(stringResource(R.string.appt_closed), AppointmentTags.CLOSED)
            is AppointmentEditUiState.Editing -> Editing(state, onEvent, onPick = { picking = it })
        }
    }
    if (state is AppointmentEditUiState.CalendarCheck && !state.busy) {
        CalendarWarningDialog(
            state.warning,
            { onEvent(AppointmentEditEvent.CalendarContinue) },
            { onEvent(AppointmentEditEvent.CalendarCancel) },
        )
    }
    val editing = state as? AppointmentEditUiState.Editing ?: return
    picking?.let { which -> Picker(which, editing.form, onEvent) { picking = null } }
}

@Composable
private fun Picker(which: Picking, form: AppointmentForm, onEvent: (AppointmentEditEvent) -> Unit, done: () -> Unit) {
    when (which) {
        Picking.DATE -> DayPickerDialog(form.dateEpochDay, onPick = {
            onEvent(AppointmentEditEvent.SetDate(it))
            done()
        }, onClear = null, onDismiss = done)
        Picking.TIME -> TimeDialog(form.minuteOfDay, onPick = {
            onEvent(AppointmentEditEvent.SetTime(it))
            done()
        }, onDismiss = done)
    }
}

@Composable
private fun Editing(state: AppointmentEditUiState.Editing, onEvent: (AppointmentEditEvent) -> Unit, onPick: (Picking) -> Unit) {
    val form = state.form
    val shown = if (form.showIssues) state.issues else emptySet()
    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(bottom = 24.dp)) {
        state.message?.let { message -> EditMessage(message, onEvent) }
        When(state, shown, onEvent, onPick)
        Fields(form, shown, onEvent)
        if (state.directMode) Reminder(form.reminder, onEvent)
        ShareOptions(form, AppointmentIssue.OWN_TITLE_INVALID in shown, onEvent)
        Issues(shown)
        if (state.busy) {
            CircularProgressIndicator(Modifier.padding(8.dp).testTag(AppointmentTags.SAVING))
        } else {
            Button(
                onClick = { onEvent(AppointmentEditEvent.Save) },
                modifier = Modifier.fillMaxWidth().heightIn(min = TouchTarget).testTag(AppointmentTags.SAVE),
            ) { Text(stringResource(R.string.action_save)) }
        }
    }
}

@Composable
private fun EditMessage(message: AppointmentMessage, onEvent: (AppointmentEditEvent) -> Unit) {
    val reload: (@Composable () -> Unit)? = if (message == AppointmentMessage.CHANGED) {
        {
            TextButton(
                onClick = { onEvent(AppointmentEditEvent.Reload) },
                modifier = Modifier.heightIn(min = TouchTarget).testTag(AppointmentTags.RELOAD),
            ) { Text(stringResource(R.string.appt_reload)) }
        }
    } else {
        null
    }
    AppointmentMessageCard(message, { onEvent(AppointmentEditEvent.DismissMessage) }, reload)
}

/** Date, all day, time, duration, the gap or overlap note, and the zone. */
@Composable
private fun When(
    state: AppointmentEditUiState.Editing,
    issues: Set<AppointmentIssue>,
    onEvent: (AppointmentEditEvent) -> Unit,
    onPick: (Picking) -> Unit,
) {
    val form = state.form
    val locale = currentLocale()
    DayButton(stringResource(R.string.appt_field_date), form.dateEpochDay, "", AppointmentTags.DATE, { onPick(Picking.DATE) })
    SwitchRow(stringResource(R.string.appt_field_all_day), null, form.allDay, AppointmentTags.ALL_DAY) {
        onEvent(AppointmentEditEvent.SetAllDay(it))
    }
    if (!form.allDay) {
        OutlinedButton(onClick = { onPick(Picking.TIME) }, modifier = Modifier.heightIn(min = TouchTarget).testTag(AppointmentTags.TIME)) {
            Icon(Icons.Filled.Schedule, contentDescription = null)
            Text(
                stringResource(
                    R.string.label_value,
                    stringResource(R.string.appt_field_time),
                    AppointmentText.clock(form.minuteOfDay, locale),
                ),
                modifier = Modifier.padding(start = 8.dp),
            )
        }
        AppointmentField(
            form.duration,
            stringResource(R.string.appt_field_duration),
            AppointmentTags.DURATION,
            AppointmentIssue.DURATION_OUT_OF_RANGE in issues,
            { onEvent(AppointmentEditEvent.SetDuration(it)) },
            keyboard = KeyboardType.Number,
        )
    }
    state.note?.let { Note(it, form.zoneId) }
    Zone(form.zoneId, state.deviceZone, onEvent)
}

@Composable
private fun Note(note: TimeNote, zoneId: String) {
    val zone = AppointmentText.zoneName(zoneId)
    val text = when (note) {
        is TimeNote.Gap -> stringResource(R.string.appt_note_gap, zone, AppointmentText.clock(note.savedMinute, currentLocale()))
        TimeNote.Overlap -> stringResource(R.string.appt_note_overlap, zone)
    }
    Card(Modifier.fillMaxWidth().testTag(AppointmentTags.TIME_NOTE)) {
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(16.dp))
    }
}

@Composable
private fun Zone(zoneId: String, deviceZone: String, onEvent: (AppointmentEditEvent) -> Unit) {
    Text(
        stringResource(R.string.appt_field_zone, AppointmentText.zoneName(zoneId)),
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.testTag(AppointmentTags.ZONE),
    )
    if (zoneId != deviceZone) {
        OutlinedButton(
            onClick = { onEvent(AppointmentEditEvent.UseZone(deviceZone)) },
            modifier = Modifier.heightIn(min = TouchTarget).testTag(AppointmentTags.USE_DEVICE_ZONE),
        ) { Text(stringResource(R.string.appt_use_device_zone)) }
    }
}

@Composable
private fun Fields(form: AppointmentForm, issues: Set<AppointmentIssue>, onEvent: (AppointmentEditEvent) -> Unit) {
    AppointmentField(
        form.reason,
        stringResource(R.string.appt_field_reason),
        AppointmentTags.REASON,
        AppointmentIssue.REASON_INVALID in issues,
        {
            onEvent(AppointmentEditEvent.SetReason(it))
        },
    )
    AppointmentField(
        form.provider,
        stringResource(R.string.appt_field_provider),
        AppointmentTags.PROVIDER,
        AppointmentIssue.PROVIDER_INVALID in issues,
        { onEvent(AppointmentEditEvent.SetProvider(it)) },
    )
    AppointmentField(
        form.place,
        stringResource(
            R.string.appt_field_place,
        ),
        AppointmentTags.PLACE,
        AppointmentIssue.PLACE_INVALID in issues,
        {
            onEvent(AppointmentEditEvent.SetPlace(it))
        },
    )
    AppointmentField(
        form.notes,
        stringResource(R.string.appt_field_notes),
        AppointmentTags.NOTES,
        AppointmentIssue.NOTES_INVALID in issues,
        { onEvent(AppointmentEditEvent.SetNotes(it)) },
        singleLine = false,
    )
}

/** The event reminder: shown only in direct calendar mode (owner decision 4). */
@Composable
private fun Reminder(choice: ReminderChoice, onEvent: (AppointmentEditEvent) -> Unit) {
    Column(Modifier.testTag(AppointmentTags.REMINDER)) {
        Text(stringResource(R.string.appt_reminder), style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ReminderChoice.entries.forEach { option ->
                FilterChip(
                    selected = option == choice,
                    onClick = { onEvent(AppointmentEditEvent.SetReminder(option)) },
                    label = { Text(stringResource(AppointmentText.reminder(option))) },
                    modifier = Modifier.heightIn(min = TouchTarget).testTag(AppointmentTags.reminder(option)),
                )
            }
        }
        Text(stringResource(R.string.appt_reminder_hint), style = MaterialTheme.typography.bodySmall)
    }
}

/**
 * What may leave in a calendar event or file: the opt-ins, the own title, and a live preview of the exact lines and the
 * time. Everything is off by default; the person's name is never part of it (owner decisions 2 and 3).
 */
@Composable
private fun ShareOptions(form: AppointmentForm, titleError: Boolean, onEvent: (AppointmentEditEvent) -> Unit) {
    val share = form.share
    Text(
        stringResource(R.string.cal_share_heading),
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.semantics {
            heading()
        },
    )
    Text(stringResource(R.string.cal_share_hint), style = MaterialTheme.typography.bodySmall)
    listOf(
        Triple(ShareField.REASON, R.string.cal_share_reason, share.reason),
        Triple(ShareField.PROVIDER, R.string.cal_share_provider, share.provider),
        Triple(ShareField.PLACE, R.string.cal_share_place, share.place),
        Triple(ShareField.NOTES, R.string.cal_share_notes, share.notes),
    ).forEach { (field, label, on) ->
        Row(
            Modifier.fillMaxWidth().heightIn(min = TouchTarget).toggleable(
                value = on,
                role = Role.Checkbox,
                onValueChange = { onEvent(AppointmentEditEvent.SetShare(field, it)) },
            ).testTag(AppointmentTags.share(field)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = on, onCheckedChange = null)
            Text(stringResource(label), modifier = Modifier.padding(start = 8.dp))
        }
    }
    AppointmentField(
        share.ownTitle.orEmpty(),
        stringResource(R.string.cal_own_title),
        AppointmentTags.SHARE_OWN_TITLE,
        titleError,
        { onEvent(AppointmentEditEvent.SetOwnTitle(it)) },
    )
    Preview(form)
}

@Composable
private fun Preview(form: AppointmentForm) {
    val labels = EventLabels(stringResource(R.string.event_default_title), stringResource(R.string.event_provider_prefix))
    Card(Modifier.fillMaxWidth().testTag(AppointmentTags.SHARE_PREVIEW)) {
        Column(Modifier.padding(16.dp)) {
            Text(stringResource(R.string.cal_preview), style = MaterialTheme.typography.labelLarge)
            AppointmentForms.preview(form, labels).forEach { Text(it, style = MaterialTheme.typography.bodyLarge) }
            Text(whenText(AppointmentForms.time(form)), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun Issues(issues: Set<AppointmentIssue>) {
    if (issues.isEmpty()) return
    Column(Modifier.testTag(AppointmentTags.ISSUES)) {
        AppointmentText.issues(issues).forEach { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
    }
}

/** The time picker dial, 24-hour or 12-hour as the device is set; no text field, so it needs no keyboard in a dialog. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeDialog(minute: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    val is24Hour = DateFormat.is24HourFormat(LocalContext.current)
    val picker = rememberTimePickerState(initialHour = minute / 60, initialMinute = minute % 60, is24Hour = is24Hour)
    AlertDialog(
        onDismissRequest = onDismiss,
        // A dialog is its own window and does not inherit the app root's resource-id setting (CUI-A11Y-001).
        modifier = Modifier.semantics { testTagsAsResourceId = true }.testTag(AppointmentTags.TIME_DIALOG),
        confirmButton = {
            TextButton(onClick = { onPick(picker.hour * 60 + picker.minute) }, modifier = Modifier.testTag(AppointmentTags.TIME_OK)) {
                Text(stringResource(R.string.action_ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag(AppointmentTags.TIME_CANCEL)) {
                Text(stringResource(R.string.action_cancel))
            }
        },
        text = {
            SecureFlagPolicy.SecureOn()
            TimePicker(state = picker)
        },
    )
}
