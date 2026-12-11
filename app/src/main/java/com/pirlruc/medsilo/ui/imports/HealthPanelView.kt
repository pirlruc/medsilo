package com.pirlruc.medsilo.ui.imports

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.data.health.HealthAvailability
import com.pirlruc.medsilo.domain.reading.ReadingKind
import com.pirlruc.medsilo.ui.readings.ReadingsText
import com.pirlruc.medsilo.ui.records.LoadingState
import com.pirlruc.medsilo.ui.records.MessageState
import com.pirlruc.medsilo.ui.records.TouchTarget

/** Declines after which the system may stop showing the dialog; the row then points to Health Connect settings. */
private const val DECLINES_BEFORE_SETTINGS = 2

/**
 * Health Connect: availability, one row per kind with its own Allow (one permission per tap) and Import, the window,
 * and "How this works". Below Android 14 it only says that import needs Android 14 or later; there is no store button.
 */
@Composable
internal fun HealthPanelView(panel: HealthPanel, onEvent: (ImportEvent) -> Unit, actions: ImportActions) {
    Column(Modifier.testTag(ImportTags.HEALTH), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when (panel.availability) {
            null -> LoadingState()
            HealthAvailability.NOT_SUPPORTED -> MessageState(stringResource(R.string.health_not_supported), ImportTags.NOT_SUPPORTED)
            HealthAvailability.UPDATE_OR_INSTALL_REQUIRED -> MessageState(stringResource(R.string.health_update), ImportTags.UPDATE)
            HealthAvailability.AVAILABLE -> Available(panel, onEvent, actions)
        }
        TextButton(
            onClick = { onEvent(ImportEvent.ShowHow(true)) },
            modifier = Modifier.heightIn(min = TouchTarget).testTag(ImportTags.HOW),
        ) {
            Text(stringResource(R.string.health_how))
        }
    }
}

@Composable
private fun Available(panel: HealthPanel, onEvent: (ImportEvent) -> Unit, actions: ImportActions) {
    panel.missing?.let {
        Text(
            stringResource(R.string.health_missing),
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.testTag(ImportTags.MISSING),
        )
    }
    Text(stringResource(R.string.health_window), style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        HealthWindow.entries.forEach { window ->
            FilterChip(
                selected = window == panel.window,
                onClick = { onEvent(ImportEvent.SetWindow(window)) },
                label = { Text(stringResource(ImportText.window(window))) },
                modifier = Modifier.heightIn(min = TouchTarget).testTag(ImportTags.window(window)),
            )
        }
    }
    ReadingKind.entries.forEach { kind -> KindRow(kind, panel, onEvent, actions) }
    listOf(R.string.health_recent_only, R.string.health_copied, R.string.health_revoke).forEach {
        Text(stringResource(it), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun KindRow(kind: ReadingKind, panel: HealthPanel, onEvent: (ImportEvent) -> Unit, actions: ImportActions) {
    val allowed = kind in panel.granted
    Card(Modifier.fillMaxWidth().testTag(ImportTags.kindRow(kind))) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                    Text(stringResource(ReadingsText.kind(kind)), fontWeight = FontWeight.SemiBold)
                    Text(
                        stringResource(if (allowed) R.string.health_allowed else R.string.health_not_allowed),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (allowed) {
                    Button(
                        onClick = { onEvent(ImportEvent.Start(kind)) },
                        modifier = Modifier.heightIn(min = TouchTarget).testTag(ImportTags.start(kind)),
                    ) {
                        Text(stringResource(R.string.health_import))
                    }
                } else {
                    OutlinedButton(
                        onClick = { actions.allow(kind) },
                        modifier = Modifier.heightIn(min = TouchTarget).testTag(ImportTags.allow(kind)),
                    ) {
                        Text(stringResource(R.string.health_allow))
                    }
                }
            }
            if (!allowed && (panel.declined[kind] ?: 0) >= DECLINES_BEFORE_SETTINGS) {
                Text(
                    stringResource(R.string.health_declined),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.testTag(ImportTags.declined(kind)),
                )
            }
        }
    }
}
