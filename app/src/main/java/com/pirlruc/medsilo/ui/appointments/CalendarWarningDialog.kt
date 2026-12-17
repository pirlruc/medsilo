package com.pirlruc.medsilo.ui.appointments

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.export.ExportWarningText
import com.pirlruc.medsilo.ui.UiText
import com.pirlruc.medsilo.ui.lock.SecureFlagPolicy

/**
 * "This leaves MedSilo's encryption": the exact lines that leave, where they go, and the fixed paragraphs for that
 * destination, with Continue and Cancel. Every word comes from [ExportWarningText] over `PlainExportWarning`, so the
 * dialog and the event or file always agree. Its window keeps FLAG_SECURE on its own (ANDROID-SEC-003).
 */
@Composable
internal fun CalendarWarningDialog(warning: CalendarWarning, onContinue: () -> Unit, onCancel: () -> Unit) {
    val resources = LocalResources.current
    val words = remember(resources) { ExportWarningText(UiText(resources)) }
    val plain = warning.warning
    AlertDialog(
        onDismissRequest = onCancel,
        properties = SecureFlagPolicy.dialog,
        // A dialog is its own window, so it does not inherit the app root's resource-id setting (CUI-A11Y-001).
        modifier = Modifier.semantics { testTagsAsResourceId = true }.testTag(AppointmentTags.CAL_WARNING),
        title = { Text(words.title()) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Card(Modifier.fillMaxWidth().testTag(AppointmentTags.CAL_WARNING_PREVIEW)) {
                    Column(Modifier.padding(12.dp)) {
                        plain.preview?.forEach { Text(it, style = MaterialTheme.typography.bodyLarge) }
                            ?: Text(words.summary(), style = MaterialTheme.typography.bodyLarge)
                    }
                }
                Text(
                    words.destination(plain),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.testTag(AppointmentTags.CAL_WARNING_DESTINATION),
                )
                words.paragraphs(plain).forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
                if (warning.secondEvent) Text(stringResource(R.string.cal_second_event), style = MaterialTheme.typography.bodyMedium)
                if (warning.copyMayExist) {
                    Text(
                        stringResource(R.string.cal_gone_copy),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.testTag(AppointmentTags.CAL_WARNING_GONE_COPY),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onContinue, modifier = Modifier.testTag(AppointmentTags.CAL_WARNING_CONTINUE)) {
                Text(words.continueLabel())
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel, modifier = Modifier.testTag(AppointmentTags.CAL_WARNING_CANCEL)) {
                Text(words.cancelLabel())
            }
        },
    )
}
