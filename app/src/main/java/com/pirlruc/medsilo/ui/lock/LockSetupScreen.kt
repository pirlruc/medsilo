package com.pirlruc.medsilo.ui.lock

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import com.pirlruc.medsilo.R

@Composable
fun LockSetupScreen(
    state: LockUiState,
    onPin: (String) -> Unit,
    onConfirm: (String) -> Unit,
    onSaved: (Boolean) -> Unit,
    onBiometric: (Boolean) -> Unit,
    onContinue: () -> Unit,
) {
    val enabled = !state.working
    LockScreenColumn {
        MedSiloBrand()
        Text(stringResource(R.string.setup_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Text(
            stringResource(R.string.setup_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        PinSecretField(state.pin, onPin, stringResource(R.string.setup_pin_label), enabled, tag = "setup_pin")
        PinSecretField(
            state.pinConfirm,
            onConfirm,
            stringResource(R.string.setup_pin_confirm),
            enabled,
            ImeAction.Done,
            onContinue,
            "setup_pin_confirm",
        )
        Text(stringResource(R.string.recover_code), style = MaterialTheme.typography.titleMedium)
        RecoveryCodeRow(state.recoveryCode, enabled)
        Text(
            stringResource(R.string.setup_write_down),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        CheckRow(state.recoveryConfirm, enabled, stringResource(R.string.setup_saved_check), "setup_saved", onSaved)
        if (state.biometricAvailable) {
            CheckRow(state.biometric, enabled, stringResource(R.string.setup_bio_check), "setup_biometric", onBiometric)
        }
        LockError(state.error)
        LockWorkingIndicator(state.working)
        Button(onClick = onContinue, enabled = enabled, modifier = Modifier.fillMaxWidth().testTag("setup_continue")) {
            Text(stringResource(R.string.setup_continue))
        }
    }
}
