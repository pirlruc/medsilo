package com.pirlruc.medsilo.ui.records

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.ui.lock.SecureFlagPolicy
import java.util.Locale

/** The UI locale, read so that a configuration change recomposes. */
@Composable
internal fun currentLocale(): Locale = LocalConfiguration.current.locales[0]

/** Minimum touch target (ANDROID-A11Y-001). */
internal val TouchTarget = 48.dp

private const val DAY_MS = 86_400_000L

@Composable
internal fun RecordsTopBar(title: String, onBack: () -> Unit, actions: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().heightIn(min = TouchTarget), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack, modifier = Modifier.testTag(RecordsTags.BACK)) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
        }
        Text(
            title,
            style = MaterialTheme.typography.titleLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        actions()
    }
}

@Composable
internal fun LoadingState(modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize().testTag(RecordsTags.LOADING), horizontalAlignment = Alignment.CenterHorizontally) {
        CircularProgressIndicator(Modifier.padding(32.dp))
    }
}

@Composable
internal fun MessageState(message: String, tag: String, action: (@Composable () -> Unit)? = null) {
    Column(
        Modifier.fillMaxWidth().padding(24.dp).testTag(tag),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(message, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        action?.invoke()
    }
}

@Composable
internal fun ErrorState(message: String, onRetry: () -> Unit) {
    MessageState(message, RecordsTags.ERROR) {
        Button(onClick = onRetry, modifier = Modifier.heightIn(min = TouchTarget).testTag(RecordsTags.RETRY)) {
            Text(stringResource(R.string.action_retry))
        }
    }
}

/** A destructive confirmation. FLAG_SECURE is kept on the dialog window (ANDROID-SEC-003). */
@Composable
internal fun ConfirmDialog(title: String, body: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        // The window keeps FLAG_SECURE on every recomposition, whatever the activity's window has (ANDROID-SEC-003).
        properties = SecureFlagPolicy.dialog,
        // A dialog is its own window, so it does not inherit the app root's resource-id setting (CUI-A11Y-001).
        modifier = Modifier.semantics { testTagsAsResourceId = true }.testTag(RecordsTags.CONFIRM),
        title = { Text(title) },
        text = {
            SecureFlagPolicy.SecureOn()
            Text(body)
        },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = Modifier.testTag(RecordsTags.CONFIRM_YES)) {
                Text(confirm, color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag(RecordsTags.CONFIRM_NO)) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

/** A button showing a day, or [emptyLabel]; it asks the parent to open the picker. */
@Composable
internal fun DayButton(
    label: String,
    epochDay: Long?,
    emptyLabel: String,
    tag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val value = epochDay?.let { RecordsText.day(it, currentLocale()) } ?: emptyLabel
    OutlinedButton(onClick = onClick, modifier = modifier.heightIn(min = TouchTarget).testTag(tag)) {
        Icon(Icons.Filled.CalendarMonth, contentDescription = null)
        Text(
            stringResource(R.string.label_value, label, value),
            modifier = Modifier.padding(start = 8.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Date picker in UTC days. [onClear] null hides the Clear button (a required date). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DayPickerDialog(epochDay: Long?, onPick: (Long) -> Unit, onClear: (() -> Unit)?, onDismiss: () -> Unit) {
    val picker = rememberDatePickerState(initialSelectedDateMillis = epochDay?.let { it * DAY_MS })
    DatePickerDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag(RecordsTags.DATE_DIALOG),
        confirmButton = {
            TextButton(
                onClick = { picker.selectedDateMillis?.let { onPick(Math.floorDiv(it, DAY_MS)) } ?: onDismiss() },
                modifier = Modifier.testTag(RecordsTags.DATE_OK),
            ) { Text(stringResource(R.string.action_ok)) }
        },
        dismissButton = {
            Row {
                if (onClear != null) {
                    TextButton(onClick = onClear, modifier = Modifier.testTag(RecordsTags.DATE_CLEAR)) {
                        Text(stringResource(R.string.action_clear))
                    }
                }
                TextButton(onClick = onDismiss, modifier = Modifier.testTag(RecordsTags.DATE_CANCEL)) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        },
    ) {
        SecureFlagPolicy.SecureOn()
        DatePicker(state = picker)
    }
}
