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

/** The actions of [this] view model. */
fun LockViewModel.securityActions(): SecurityActions = SecurityActions(
    onToggleBiometric = ::requestToggleBiometric,
    onRotateRecovery = ::requestRotateRecovery,
    onRetryRotate = ::retryRotateRecovery,
    onChangePin = ::requestChangePin,
    onDismissRecovery = ::clearNewRecovery,
    onConfirm = ::confirmSensitiveAction,
    onCancel = ::cancelSensitiveAction,
    onPin = ::setPin,
    onNewPin = ::setPinConfirm,
)

@Composable
fun SecuritySettingsCard(state: LockUiState, actions: SecurityActions) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.lock_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                stringResource(R.string.lock_card_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (state.pendingSensitiveAction != null) {
                ConfirmSensitivePin(state, actions)
            } else {
                SecurityButtons(state, actions)
            }
            if (state.newRecoveryCode != null) {
                RecoveryCodeRow(state.newRecoveryCode, enabled = !state.working)
                if (state.rotationUncertain) {
                    Button(onClick = actions.onRetryRotate, enabled = !state.working, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.lock_rotate_retry))
                    }
                }
                TextButton(onClick = actions.onDismissRecovery) { Text(stringResource(R.string.lock_saved)) }
            }
            state.status?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
}

@Composable
private fun SecurityButtons(state: LockUiState, actions: SecurityActions) {
    if (state.biometricAvailable) {
        Button(onClick = actions.onToggleBiometric, enabled = !state.working, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(if (state.biometric) R.string.bio_disable else R.string.bio_enable))
        }
    }
    Button(onClick = actions.onChangePin, enabled = !state.working, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.lock_change_pin))
    }
    Button(onClick = actions.onRotateRecovery, enabled = !state.working, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.lock_rotate))
    }
}

@Composable
private fun ConfirmSensitivePin(state: LockUiState, actions: SecurityActions) {
    val changing = state.pendingSensitiveAction == SensitiveLockAction.CHANGE_PIN
    val label = stringResource(
        when (state.pendingSensitiveAction) {
            SensitiveLockAction.ROTATE_RECOVERY -> R.string.lock_confirm_rotate
            SensitiveLockAction.TOGGLE_BIOMETRIC -> R.string.lock_confirm_biometric
            SensitiveLockAction.CHANGE_PIN -> R.string.lock_confirm_change_pin
            null -> R.string.lock_confirm_default
        },
    )
    Text(label, style = MaterialTheme.typography.bodyMedium)
    PinSecretField(
        value = state.pin,
        onValueChange = actions.onPin,
        label = stringResource(R.string.lock_pin),
        enabled = !state.working,
        imeAction = if (changing) ImeAction.Next else ImeAction.Done,
        onDone = actions.onConfirm,
    )
    if (changing) {
        PinSecretField(
            value = state.pinConfirm,
            onValueChange = actions.onNewPin,
            label = stringResource(R.string.lock_new_pin_label),
            enabled = !state.working,
            imeAction = ImeAction.Done,
            onDone = actions.onConfirm,
        )
    }
    Button(onClick = actions.onConfirm, enabled = !state.working, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.lock_confirm))
    }
    TextButton(onClick = actions.onCancel, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.action_cancel)) }
}
