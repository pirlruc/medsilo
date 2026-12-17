package com.pirlruc.medsilo.ui.appointments

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.domain.appointment.PermissionAsk
import com.pirlruc.medsilo.ui.medication.SwitchRow
import com.pirlruc.medsilo.ui.records.LoadingState
import com.pirlruc.medsilo.ui.records.MessageState
import com.pirlruc.medsilo.ui.records.RecordsTopBar
import com.pirlruc.medsilo.ui.records.TouchTarget

/** The open person's calendar settings: direct mode, the manageable-calendar picker and Remove all. Names no person. */
@Composable
fun CalendarSettingsScreen(state: CalendarSettingsUiState, onEvent: (CalendarSettingsEvent) -> Unit, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp).verticalScroll(rememberScrollState()).testTag(AppointmentTags.SETTINGS)) {
        RecordsTopBar(stringResource(R.string.cal_settings_title), onBack)
        when (state) {
            CalendarSettingsUiState.Loading -> LoadingState()
            CalendarSettingsUiState.Closed -> MessageState(stringResource(R.string.appt_closed), AppointmentTags.CLOSED)
            is CalendarSettingsUiState.Shown -> Shown(state, onEvent)
        }
    }
    if (state is CalendarSettingsUiState.Shown) SettingsDialogs(state, onEvent)
}

@Composable
private fun Shown(state: CalendarSettingsUiState.Shown, onEvent: (CalendarSettingsEvent) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(bottom = 24.dp)) {
        SwitchRow(
            stringResource(R.string.cal_settings_switch),
            stringResource(R.string.cal_settings_switch_hint),
            state.setting.directEnabled,
            AppointmentTags.SETTINGS_SWITCH,
        ) { if (state.busy == null) onEvent(CalendarSettingsEvent.Toggle(it)) }
        Hint(stringResource(R.string.cal_settings_off_hint))
        Access(state, onEvent)
        if (state.setting.directEnabled && state.access == PermissionAsk.ON) Picker(state, onEvent)
        if (state.failed) Line(stringResource(R.string.cal_settings_failed), AppointmentTags.SETTINGS_FAILED, error = true)
        RemoveAll(state, onEvent)
    }
}

/** Asking, refused for good, or off while calendar updates are on. */
@Composable
private fun Access(state: CalendarSettingsUiState.Shown, onEvent: (CalendarSettingsEvent) -> Unit) {
    when {
        state.busy == SettingsBusy.ASKING -> Line(stringResource(R.string.cal_settings_asking), AppointmentTags.SETTINGS_ASKING)
        state.access == PermissionAsk.BLOCKED -> {
            Line(stringResource(R.string.cal_settings_blocked), AppointmentTags.SETTINGS_BLOCKED)
            OutlinedButton(
                onClick = { onEvent(CalendarSettingsEvent.OpenSettings) },
                modifier = Modifier.heightIn(min = TouchTarget).testTag(AppointmentTags.SETTINGS_OPEN),
            ) { Text(stringResource(R.string.cal_settings_open)) }
        }
        state.setting.directEnabled && state.access == PermissionAsk.ASK -> {
            Line(stringResource(R.string.cal_settings_access_off), AppointmentTags.SETTINGS_ACCESS_OFF)
            OutlinedButton(
                onClick = { onEvent(CalendarSettingsEvent.Toggle(true)) },
                modifier = Modifier.heightIn(min = TouchTarget).testTag(AppointmentTags.SETTINGS_ALLOW),
            ) { Text(stringResource(R.string.cal_settings_allow)) }
        }
    }
}

@Composable
private fun Picker(state: CalendarSettingsUiState.Shown, onEvent: (CalendarSettingsEvent) -> Unit) {
    val calendars = state.calendars
    when {
        state.available == false -> Line(stringResource(R.string.cal_no_storage), AppointmentTags.SETTINGS_NO_STORAGE)
        calendars == null -> CircularProgressIndicator(Modifier.size(24.dp))
        calendars.isEmpty() -> Line(stringResource(R.string.cal_settings_none), AppointmentTags.SETTINGS_NONE)
        else -> {
            Text(
                stringResource(R.string.cal_settings_pick),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.semantics {
                    heading()
                },
            )
            Hint(stringResource(R.string.cal_settings_pick_hint))
            if (state.selectedMissing) Line(stringResource(R.string.cal_settings_missing), AppointmentTags.SETTINGS_MISSING, error = true)
            CalendarList(calendars, state, onEvent)
            Text(
                stringResource(R.string.cal_settings_shared_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag(AppointmentTags.SETTINGS_SHARED_HINT),
            )
        }
    }
}

/**
 * The calendars in [pickerOrder]. When the list first shows the chosen calendar, its row is scrolled into view, so a
 * choice far down a long list is seen without searching for it. A tap changes the choice on a row already in view.
 */
@Composable
private fun CalendarList(calendars: List<CalendarChoice>, state: CalendarSettingsUiState.Shown, onEvent: (CalendarSettingsEvent) -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    val ordered = remember(calendars, locale) { pickerOrder(calendars, locale) }
    val chosen = ordered.firstOrNull { it.isChosen(state.setting) }?.id
    val requester = remember { BringIntoViewRequester() }
    Column(Modifier.selectableGroup()) {
        ordered.forEach {
            val reveal = if (it.id == chosen) Modifier.bringIntoViewRequester(requester) else Modifier
            CalendarRow(it, state.setting, enabled = state.busy == null, onEvent, reveal)
        }
    }
    LaunchedEffect(chosen) { if (chosen != null) requester.bringIntoView() }
}

private fun CalendarChoice.isChosen(setting: CalendarSettingView): Boolean = id == setting.calendarId && fingerprint == setting.fingerprint

@Composable
private fun CalendarRow(
    calendar: CalendarChoice,
    setting: CalendarSettingView,
    enabled: Boolean,
    onEvent: (CalendarSettingsEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val selected = calendar.isChosen(setting)
    Row(
        modifier.fillMaxWidth().heightIn(min = TouchTarget).selectable(
            selected = selected,
            enabled = enabled,
            role = Role.RadioButton,
            onClick = { onEvent(CalendarSettingsEvent.Pick(calendar.id)) },
        ).testTag(AppointmentTags.calendar(calendar.id)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(Modifier.padding(start = 8.dp)) {
            Text(calendar.displayName, style = MaterialTheme.typography.bodyLarge)
            Hint(if (calendar.onPhoneOnly) stringResource(R.string.cal_settings_local) else calendar.accountName)
        }
    }
}

@Composable
private fun RemoveAll(state: CalendarSettingsUiState.Shown, onEvent: (CalendarSettingsEvent) -> Unit) {
    if (state.busy == SettingsBusy.REMOVING) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag(AppointmentTags.SETTINGS_REMOVING)) {
            CircularProgressIndicator(Modifier.size(24.dp))
            Text(stringResource(R.string.cal_settings_removing), modifier = Modifier.padding(start = 12.dp))
        }
    } else {
        OutlinedButton(
            onClick = { onEvent(CalendarSettingsEvent.AskRemoveAll) },
            enabled = state.busy == null,
            modifier = Modifier.heightIn(min = TouchTarget).testTag(AppointmentTags.SETTINGS_REMOVE_ALL),
        ) { Text(stringResource(R.string.cal_settings_remove_all)) }
    }
    Hint(stringResource(R.string.cal_settings_remove_all_hint))
    state.report?.let { Report(it, onEvent) }
}

@Composable
private fun Report(report: RemoveAllReport, onEvent: (CalendarSettingsEvent) -> Unit) {
    Card(Modifier.fillMaxWidth().testTag(AppointmentTags.SETTINGS_REPORT).semantics { liveRegion = LiveRegionMode.Polite }) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
            val lines = listOf(
                R.plurals.cal_report_removed to report.removed,
                R.plurals.cal_report_failed to report.failed,
                R.plurals.cal_note_copies_left to report.extraCopies,
                R.plurals.cal_report_not_ready to report.notReady,
                R.plurals.cal_report_updates_off to report.updatesOff,
                R.plurals.cal_report_waiting to report.waiting,
                R.plurals.cal_report_still_there to report.stillThere,
            ).filter { it.second > 0 }
            if (lines.isEmpty()) Text(stringResource(R.string.cal_settings_nothing_removed))
            lines.forEach { (id, count) -> Text(pluralStringResource(id, count, count)) }
        }
        Row(Modifier.fillMaxWidth().padding(end = 8.dp), horizontalArrangement = Arrangement.End) {
            TextButton(
                onClick = { onEvent(CalendarSettingsEvent.DismissReport) },
                modifier = Modifier.heightIn(min = TouchTarget),
            ) { Text(stringResource(R.string.action_dismiss)) }
        }
    }
}

@Composable
private fun SettingsDialogs(state: CalendarSettingsUiState.Shown, onEvent: (CalendarSettingsEvent) -> Unit) {
    val dismiss = { onEvent(CalendarSettingsEvent.DismissDialog) }
    when (state.dialog) {
        SettingsDialog.REMOVE_ALL -> AppointmentConfirm(
            title = stringResource(R.string.cal_settings_remove_title),
            body = stringResource(R.string.cal_settings_remove_body),
            confirm = stringResource(R.string.cal_settings_remove_confirm),
            dismiss = stringResource(R.string.action_cancel),
            onConfirm = { onEvent(CalendarSettingsEvent.ConfirmRemoveAll) },
            onDismiss = dismiss,
        )
        SettingsDialog.TURNED_OFF -> AppointmentConfirm(
            title = stringResource(R.string.cal_settings_off_title),
            body = stringResource(if (state.revokeOffered) R.string.cal_settings_off_revoke_body else R.string.cal_settings_off_open_body),
            confirm = stringResource(if (state.revokeOffered) R.string.cal_settings_revoke else R.string.cal_settings_open),
            dismiss = stringResource(R.string.cal_settings_keep),
            onConfirm = { onEvent(if (state.revokeOffered) CalendarSettingsEvent.Revoke else CalendarSettingsEvent.OpenSettings) },
            onDismiss = dismiss,
        )
        null -> Unit
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Line(text: String, tag: String, error: Boolean = false) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.testTag(tag),
    )
}
