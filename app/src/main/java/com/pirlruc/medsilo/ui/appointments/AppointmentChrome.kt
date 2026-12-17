package com.pirlruc.medsilo.ui.appointments

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.domain.appointment.AppointmentTime
import com.pirlruc.medsilo.ui.lock.SecureFlagPolicy
import com.pirlruc.medsilo.ui.records.TouchTarget
import com.pirlruc.medsilo.ui.records.currentLocale

/** "Wed, 16 Dec 2026 · 10:00 – 10:30", or "… · All day", in the appointment's own zone. */
@Composable
internal fun whenText(time: AppointmentTime): String {
    val locale = currentLocale()
    val day = AppointmentText.weekdayDate(time.date, locale)
    val hours = when (time) {
        is AppointmentTime.AllDay -> stringResource(R.string.appt_all_day)
        is AppointmentTime.Timed ->
            stringResource(R.string.appt_time_range, AppointmentText.clock(time.minuteOfDay, locale), AppointmentText.end(time, locale))
    }
    return stringResource(R.string.appt_date_time, day, hours)
}

/** A fixed message with an optional [action] next to Dismiss. */
@Composable
internal fun AppointmentMessageCard(message: AppointmentMessage, onDismiss: () -> Unit, action: (@Composable () -> Unit)? = null) {
    Card(Modifier.fillMaxWidth().testTag(AppointmentTags.MESSAGE)) {
        Text(
            stringResource(AppointmentText.message(message)),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp),
        )
        Row(Modifier.fillMaxWidth().padding(end = 8.dp), horizontalArrangement = Arrangement.End) {
            action?.invoke()
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = TouchTarget).testTag(AppointmentTags.MESSAGE_DISMISS)) {
                Text(stringResource(R.string.action_dismiss))
            }
        }
    }
}

/**
 * A confirmation with its own dismiss label ("Keep" beside "Cancel appointment"). Its window keeps FLAG_SECURE on its
 * own (ANDROID-SEC-003).
 */
@Composable
internal fun AppointmentConfirm(
    title: String,
    body: String,
    confirm: String,
    dismiss: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    extra: (@Composable () -> Unit)? = null,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = SecureFlagPolicy.dialog,
        // A dialog is its own window, so it does not inherit the app root's resource-id setting (CUI-A11Y-001).
        modifier = Modifier.semantics { testTagsAsResourceId = true }.testTag(AppointmentTags.CONFIRM),
        title = { Text(title) },
        text = {
            Column {
                Text(body)
                extra?.invoke()
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = Modifier.testTag(AppointmentTags.CONFIRM_YES)) {
                Text(confirm, color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag(AppointmentTags.CONFIRM_NO)) { Text(dismiss) }
        },
    )
}

/** A labelled text field; [error] marks it red. Notes are the only multi-line field. */
@Composable
internal fun AppointmentField(
    value: String,
    label: String,
    tag: String,
    error: Boolean,
    onChange: (String) -> Unit,
    singleLine: Boolean = true,
    keyboard: KeyboardType = KeyboardType.Text,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = singleLine,
        minLines = if (singleLine) 1 else 3,
        isError = error,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        modifier = Modifier.fillMaxWidth().testTag(tag),
    )
}

/** A small label in a row of badges. [error] uses the error colour (Cancelled). */
@Composable
internal fun AppointmentBadge(text: String, tag: String? = null, error: Boolean = false) {
    val color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    val modifier = tag?.let { Modifier.testTag(it) } ?: Modifier
    Text(text, style = MaterialTheme.typography.labelLarge, color = color, modifier = modifier)
}
