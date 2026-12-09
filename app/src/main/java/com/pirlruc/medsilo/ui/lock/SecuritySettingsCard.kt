package com.pirlruc.medsilo.ui.lock

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.pirlruc.medsilo.R

@Composable
fun SecuritySettingsCard(
    state: LockUiState,
    onToggleBiometric: () -> Unit,
    onRotateRecovery: () -> Unit,
    onDismissRecovery: () -> Unit,
    onConfirmSensitive: () -> Unit,
    onCancelSensitive: () -> Unit,
    onPin: (String) -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.lock_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                "PIN, recovery, and optional biometrics each wrap the records key. " +
                    "Changing biometrics or the recovery code requires the current PIN.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (state.pendingSensitiveAction != null) {
                ConfirmSensitivePin(
                    state = state,
                    onPin = onPin,
                    onConfirm = onConfirmSensitive,
                    onCancel = onCancelSensitive,
                )
            } else {
                if (state.biometricAvailable) {
                    Button(onClick = onToggleBiometric, enabled = !state.working, modifier = Modifier.fillMaxWidth()) {
                        Text(if (state.biometric) "Disable biometric unlock" else "Enable biometric unlock")
                    }
                }
                Button(onClick = onRotateRecovery, enabled = !state.working, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.lock_rotate))
                }
            }
            if (state.newRecoveryCode != null) {
                RecoveryCodeRow(state.newRecoveryCode, enabled = !state.working)
                TextButton(onClick = onDismissRecovery) { Text(stringResource(R.string.lock_saved)) }
            }
            state.status?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
}

@Composable
private fun ConfirmSensitivePin(state: LockUiState, onPin: (String) -> Unit, onConfirm: () -> Unit, onCancel: () -> Unit) {
    val label =
        when (state.pendingSensitiveAction) {
            SensitiveLockAction.ROTATE_RECOVERY -> "Enter PIN to generate a new recovery code"
            SensitiveLockAction.TOGGLE_BIOMETRIC -> "Enter PIN to change biometric unlock"
            null -> "Enter PIN"
        }
    Text(label, style = MaterialTheme.typography.bodyMedium)
    PinSecretField(
        value = state.pin,
        onValueChange = onPin,
        label = stringResource(R.string.lock_pin),
        enabled = !state.working,
        imeAction = ImeAction.Done,
        onDone = onConfirm,
    )
    Button(onClick = onConfirm, enabled = !state.working, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.lock_confirm))
    }
    TextButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.action_cancel)) }
}
