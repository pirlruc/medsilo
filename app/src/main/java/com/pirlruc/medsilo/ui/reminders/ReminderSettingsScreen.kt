package com.pirlruc.medsilo.ui.reminders

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.ui.records.RecordsTopBar
import com.pirlruc.medsilo.ui.records.TouchTarget

/** What the person did on the reminder settings. The route turns each into a system screen or dialog. */
sealed interface ReminderSettingsEvent {
    /** Show the notification permission dialog (state [NotificationAccess.ASK]). */
    data object AllowNotifications : ReminderSettingsEvent

    /** Open the app's notification settings (state [NotificationAccess.BLOCKED]). */
    data object OpenNotificationSettings : ReminderSettingsEvent

    /** Open the exact-alarm grant (state [ExactAccess.OFF]). */
    data object AllowExact : ReminderSettingsEvent

    /** Open the dose reminder channel's settings. */
    data object OpenChannel : ReminderSettingsEvent
}

/** Test tags of the reminder settings. Fixed words only: nothing here names a person or a medicine. */
object ReminderTags {
    const val SCREEN = "rem_settings"
    const val CARD = "rem_settings_card"
    const val NOTIFICATIONS_STATE = "rem_notifications_state"
    const val NOTIFICATIONS_ALLOW = "rem_notifications_allow"
    const val NOTIFICATIONS_SETTINGS = "rem_notifications_settings"
    const val NOTIFICATIONS_NOTE = "rem_notifications_note"
    const val EXACT_ROW = "rem_exact_row"
    const val EXACT_STATE = "rem_exact_state"
    const val EXACT_ALLOW = "rem_exact_allow"
    const val EXACT_NOTE = "rem_exact_note"
    const val CHANNEL = "rem_channel"
    const val RESTART_NOTE = "rem_restart_note"
    const val ATTENTION = "rem_attention"
    const val ATTENTION_OPEN = "rem_attention_open"
    const val OPEN = "rem_settings_open"
}

/** The full reminder settings screen, reached from the medicine list. Permission rows only (review F20). */
@Composable
fun ReminderSettingsScreen(access: ReminderAccess, onEvent: (ReminderSettingsEvent) -> Unit, onBack: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(horizontal = 16.dp).verticalScroll(rememberScrollState()).testTag(ReminderTags.SCREEN),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RecordsTopBar(stringResource(R.string.rem_title), onBack)
        ReminderAccessSection(access, onEvent)
        Text(stringResource(R.string.rem_scope_note), style = MaterialTheme.typography.bodySmall)
    }
}

/** The same rows as a card on the app settings screen, which opens before any person does. */
@Composable
fun ReminderSettingsCard(access: ReminderAccess, onEvent: (ReminderSettingsEvent) -> Unit) {
    Card(Modifier.fillMaxWidth().testTag(ReminderTags.CARD)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                stringResource(R.string.rem_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { heading() },
            )
            ReminderAccessSection(access, onEvent)
        }
    }
}

/** Notifications, exact timing (API 31 and later), the channel link and the fixed notes. */
@Composable
fun ReminderAccessSection(access: ReminderAccess, onEvent: (ReminderSettingsEvent) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        NotificationsRow(access.notifications, onEvent)
        if (access.exact != ExactAccess.NOT_NEEDED) ExactRow(access.exact, onEvent)
        TextButton(
            onClick = { onEvent(ReminderSettingsEvent.OpenChannel) },
            modifier = Modifier.heightIn(min = TouchTarget).testTag(ReminderTags.CHANNEL),
        ) { Text(stringResource(R.string.rem_channel)) }
        Note(stringResource(R.string.rem_restart_note), ReminderTags.RESTART_NOTE)
        Note(stringResource(R.string.rem_generic_note))
    }
}

@Composable
private fun NotificationsRow(access: NotificationAccess, onEvent: (ReminderSettingsEvent) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        StateLine(stringResource(R.string.rem_notifications), access == NotificationAccess.ON, ReminderTags.NOTIFICATIONS_STATE)
        when (access) {
            NotificationAccess.ON -> Unit
            NotificationAccess.ASK -> ActionButton(stringResource(R.string.rem_notifications_allow), ReminderTags.NOTIFICATIONS_ALLOW) {
                onEvent(ReminderSettingsEvent.AllowNotifications)
            }
            NotificationAccess.BLOCKED -> ActionButton(
                stringResource(R.string.rem_notifications_settings),
                ReminderTags.NOTIFICATIONS_SETTINGS,
            ) { onEvent(ReminderSettingsEvent.OpenNotificationSettings) }
        }
        if (access != NotificationAccess.ON) Note(stringResource(R.string.rem_notifications_off_note), ReminderTags.NOTIFICATIONS_NOTE)
    }
}

@Composable
private fun ExactRow(access: ExactAccess, onEvent: (ReminderSettingsEvent) -> Unit) {
    Column(Modifier.testTag(ReminderTags.EXACT_ROW), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        StateLine(stringResource(R.string.rem_exact), access == ExactAccess.ON, ReminderTags.EXACT_STATE)
        if (access == ExactAccess.OFF) {
            ActionButton(stringResource(R.string.rem_exact_allow), ReminderTags.EXACT_ALLOW) { onEvent(ReminderSettingsEvent.AllowExact) }
            Note(stringResource(R.string.rem_exact_off_note), ReminderTags.EXACT_NOTE)
        } else {
            Note(stringResource(R.string.rem_exact_on_note), ReminderTags.EXACT_NOTE)
        }
    }
}

/** "Notifications: On". The state is a word, never only a colour. */
@Composable
private fun StateLine(label: String, on: Boolean, tag: String) {
    Row(Modifier.fillMaxWidth().heightIn(min = TouchTarget), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        Text(
            stringResource(if (on) R.string.rem_state_on else R.string.rem_state_off),
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.testTag(tag),
        )
    }
}

@Composable
private fun ActionButton(label: String, tag: String, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = Modifier.heightIn(min = TouchTarget).testTag(tag)) { Text(label) }
}

@Composable
private fun Note(text: String, tag: String? = null) {
    val modifier = tag?.let { Modifier.testTag(it) } ?: Modifier
    Text(text, style = MaterialTheme.typography.bodySmall, modifier = modifier)
}

/** One neutral row on Today when notifications or exact timing are off, leading to the reminder settings. */
@Composable
fun ReminderAttentionRow(onOpen: () -> Unit) {
    Card(Modifier.fillMaxWidth().testTag(ReminderTags.ATTENTION)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.rem_attention), style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = onOpen, modifier = Modifier.heightIn(min = TouchTarget).testTag(ReminderTags.ATTENTION_OPEN)) {
                Text(stringResource(R.string.rem_settings_open))
            }
        }
    }
}
