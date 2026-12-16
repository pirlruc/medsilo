package com.pirlruc.medsilo.ui.appointments

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import com.pirlruc.medsilo.domain.appointment.Appointment
import com.pirlruc.medsilo.domain.appointment.AppointmentTime
import com.pirlruc.medsilo.ui.records.ErrorState
import com.pirlruc.medsilo.ui.records.LoadingState
import com.pirlruc.medsilo.ui.records.MessageState
import com.pirlruc.medsilo.ui.records.RecordsTopBar
import com.pirlruc.medsilo.ui.records.TouchTarget

/** One appointment: when, what and where, its visit record, its calendar state, and cancel or delete. */
@Composable
fun AppointmentDetailScreen(
    state: AppointmentDetailUiState,
    onEvent: (AppointmentDetailEvent) -> Unit,
    navigation: AppointmentDetailNavigation,
) {
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp).verticalScroll(rememberScrollState()).testTag(AppointmentTags.DETAIL)) {
        RecordsTopBar(stringResource(R.string.appt_detail_title), navigation.back) {
            if (state is AppointmentDetailUiState.Shown) {
                IconButton(onClick = navigation.edit, enabled = !state.busy, modifier = Modifier.testTag(AppointmentTags.EDIT_OPEN)) {
                    Icon(Icons.Filled.Edit, contentDescription = stringResource(R.string.appt_edit))
                }
            }
        }
        when (state) {
            AppointmentDetailUiState.Loading, AppointmentDetailUiState.Deleted -> LoadingState()
            AppointmentDetailUiState.Failed -> ErrorState(stringResource(R.string.appt_detail_failed)) {
                onEvent(AppointmentDetailEvent.Retry)
            }
            AppointmentDetailUiState.Missing -> MessageState(stringResource(R.string.appt_missing), AppointmentTags.MISSING)
            AppointmentDetailUiState.Closed -> MessageState(stringResource(R.string.appt_closed), AppointmentTags.CLOSED)
            is AppointmentDetailUiState.Shown -> Shown(state, onEvent, navigation)
        }
    }
    if (state is AppointmentDetailUiState.Shown) {
        Confirmation(state, onEvent)
        state.calendar.warning?.let { warning ->
            CalendarWarningDialog(warning, { onEvent(CalendarPanelEvent.Continue) }, { onEvent(CalendarPanelEvent.CancelWarning) })
        }
    }
}

@Composable
private fun Shown(
    state: AppointmentDetailUiState.Shown,
    onEvent: (AppointmentDetailEvent) -> Unit,
    navigation: AppointmentDetailNavigation,
) {
    val view = state.view
    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(bottom = 24.dp)) {
        state.message?.let { AppointmentMessageCard(it, { onEvent(AppointmentDetailEvent.DismissMessage) }) }
        Facts(view)
        Visit(view, navigation)
        Heading(stringResource(R.string.appt_calendar))
        Column(Modifier.testTag(AppointmentTags.CALENDAR)) {
            AppointmentCalendarSection(view, state.calendar, onEvent, navigation.calendarSettings)
        }
        if (state.busy) {
            CircularProgressIndicator(Modifier.padding(8.dp).testTag(AppointmentTags.BUSY))
        } else {
            Actions(view, onEvent)
        }
    }
}

@Composable
private fun Facts(view: AppointmentView) {
    val appointment = view.appointment
    Text(
        appointment.reason ?: stringResource(R.string.appt_untitled),
        style = MaterialTheme.typography.headlineSmall,
        modifier = Modifier.semantics { heading() },
    )
    if (view.cancelled) {
        Text(
            stringResource(R.string.appt_status_cancelled),
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.testTag(AppointmentTags.CANCELLED),
        )
    }
    Text(whenText(appointment.time), style = MaterialTheme.typography.titleMedium)
    Duration(appointment.time)
    if (view.otherZone) {
        Text(
            stringResource(R.string.appt_zone_label, AppointmentText.zoneName(appointment.time.zone.id)),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.testTag(AppointmentTags.ZONE_LABEL),
        )
    }
    TextFacts(appointment)
}

@Composable
private fun Duration(time: AppointmentTime) {
    if (time is AppointmentTime.Timed) {
        Text(stringResource(R.string.appt_duration_value, time.durationMinutes), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun TextFacts(appointment: Appointment) {
    listOf(
        R.string.appt_field_provider to appointment.provider,
        R.string.appt_field_place to appointment.place,
        R.string.appt_field_notes to appointment.prepNotes,
    ).forEach { (label, value) ->
        value?.let {
            Column {
                Text(stringResource(label), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(it, style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

@Composable
private fun Visit(view: AppointmentView, navigation: AppointmentDetailNavigation) {
    val recordId = view.recordId
    when {
        recordId != null -> OutlinedButton(
            onClick = { navigation.openRecord(recordId) },
            modifier = Modifier.heightIn(min = TouchTarget).testTag(AppointmentTags.OPEN_RECORD),
        ) { Text(stringResource(R.string.appt_visit_open)) }
        view.canRecordVisit -> Button(
            onClick = navigation.recordVisit,
            modifier = Modifier.heightIn(min = TouchTarget).testTag(AppointmentTags.RECORD_VISIT),
        ) { Text(stringResource(R.string.appt_visit_record)) }
    }
}

@Composable
private fun Heading(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp).semantics { heading() })
}

@Composable
private fun Actions(view: AppointmentView, onEvent: (AppointmentDetailEvent) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        if (!view.cancelled) {
            TextButton(
                onClick = { onEvent(AppointmentDetailEvent.AskCancel) },
                modifier = Modifier.heightIn(min = TouchTarget).testTag(AppointmentTags.CANCEL),
            ) { Text(stringResource(R.string.appt_cancel)) }
        }
        TextButton(
            onClick = { onEvent(AppointmentDetailEvent.AskDelete) },
            modifier = Modifier.heightIn(min = TouchTarget).testTag(AppointmentTags.DELETE),
        ) { Text(stringResource(R.string.appt_delete), color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
private fun Confirmation(state: AppointmentDetailUiState.Shown, onEvent: (AppointmentDetailEvent) -> Unit) {
    val dismiss = { onEvent(AppointmentDetailEvent.DismissConfirm) }
    when (state.confirm) {
        DetailConfirm.CANCEL -> AppointmentConfirm(
            title = stringResource(R.string.appt_cancel_title),
            body = stringResource(R.string.appt_cancel_body),
            confirm = stringResource(R.string.appt_cancel),
            dismiss = stringResource(R.string.appt_keep),
            onConfirm = { onEvent(AppointmentDetailEvent.ConfirmCancel) },
            onDismiss = dismiss,
            extra = { CancelCalendar(state, onEvent) },
        )
        DetailConfirm.DELETE_ANYWAY -> AppointmentConfirm(
            title = stringResource(R.string.cal_delete_anyway_title),
            body = stringResource(R.string.cal_delete_anyway_body),
            confirm = stringResource(R.string.cal_delete_anyway),
            dismiss = stringResource(R.string.appt_keep),
            onConfirm = { onEvent(AppointmentDetailEvent.ConfirmDeleteAnyway) },
            onDismiss = dismiss,
        )
        DetailConfirm.DELETE -> AppointmentConfirm(
            title = stringResource(R.string.appt_delete_title),
            body = stringResource(R.string.appt_delete_body),
            confirm = stringResource(R.string.appt_delete_confirm),
            dismiss = stringResource(R.string.action_cancel),
            onConfirm = { onEvent(AppointmentDetailEvent.ConfirmDelete) },
            onDismiss = dismiss,
        )
        null -> Unit
    }
}

/** In the cancel dialog: remove MedSilo's event too (checked by default), or say a hand-off event stays in the calendar app. */
@Composable
private fun CancelCalendar(state: AppointmentDetailUiState.Shown, onEvent: (AppointmentDetailEvent) -> Unit) {
    when {
        state.calendar.managed -> Row(
            Modifier.fillMaxWidth().heightIn(min = TouchTarget).toggleable(
                value = state.removeOnCancel,
                role = Role.Checkbox,
                onValueChange = { onEvent(AppointmentDetailEvent.ToggleRemoveOnCancel) },
            ).testTag(AppointmentTags.CAL_CANCEL_REMOVE),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = state.removeOnCancel, onCheckedChange = null)
            Text(stringResource(R.string.cal_cancel_remove), modifier = Modifier.padding(start = 8.dp))
        }
        state.calendar.handedOff -> Text(stringResource(R.string.cal_cancel_handed_off))
    }
}
