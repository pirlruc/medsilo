package com.pirlruc.medsilo.ui.lock

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.domain.lock.AppLockCrypto

@Composable
fun UnlockScreen(
    state: LockUiState,
    onPin: (String) -> Unit,
    onUnlock: () -> Unit,
    onBiometric: () -> Unit,
    onForgot: () -> Unit,
    onPinFallback: () -> Unit,
) {
    if (state.pendingBiometricSeal) {
        SealBiometricsPane(state, onBiometric, onPinFallback)
    } else {
        UnlockForm(state, onPin, onUnlock, onBiometric, onForgot, onPinFallback)
    }
}

@Composable
private fun UnlockForm(
    state: LockUiState,
    onPin: (String) -> Unit,
    onUnlock: () -> Unit,
    onBiometric: () -> Unit,
    onForgot: () -> Unit,
    onPinFallback: () -> Unit,
) {
    val enabled = !state.working
    val canUnlock = enabled && AppLockCrypto.pinOk(state.pin)
    val showPin = !state.biometric || !state.biometricAvailable || state.pinFallback
    LockScreenColumn {
        MedSiloBrand()
        Text(stringResource(R.string.unlock_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        UnlockHint(showPin)
        if (showPin) {
            PinSecretField(state.pin, onPin, "PIN", enabled, ImeAction.Done, onDone = { if (canUnlock) onUnlock() })
        }
        LockError(state.error)
        LockWorkingIndicator(state.working)
        if (showPin) {
            Button(onClick = onUnlock, enabled = canUnlock, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.unlock_action))
            }
        }
        if (state.biometric && state.biometricAvailable && !state.pinFallback) {
            Button(onClick = onBiometric, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.unlock_bio))
            }
            TextButton(onClick = onPinFallback, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.bio_use_pin))
            }
        }
        TextButton(onClick = onForgot, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.unlock_forgot))
        }
    }
}

@Composable
private fun UnlockHint(showPin: Boolean) {
    val text =
        if (showPin) {
            "Enter your PIN. Recovery still unwraps the records if the PIN is lost."
        } else {
            "Unlock with biometrics, or use PIN. After a biometric enrollment change you will be asked for the PIN."
        }
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun SealBiometricsPane(state: LockUiState, onBiometric: () -> Unit, onSkip: () -> Unit) {
    val enabled = !state.working
    LockScreenColumn {
        MedSiloBrand()
        Text(stringResource(R.string.bio_enable), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Text(
            "Confirm your fingerprint or face to wrap the records key. PIN and recovery stay available.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        LockError(state.error)
        LockWorkingIndicator(state.working)
        Button(onClick = onBiometric, enabled = enabled && state.biometricAvailable, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.unlock_bio))
        }
        TextButton(onClick = onSkip, enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.bio_skip)) }
    }
}

@Composable
fun RecoverPinScreen(
    state: LockUiState,
    onRecovery: (String) -> Unit,
    onNewPin: (String) -> Unit,
    onSubmit: () -> Unit,
    onBack: () -> Unit,
) {
    val enabled = !state.working
    LockScreenColumn {
        MedSiloBrand()
        Text(stringResource(R.string.recover_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Text(
            "Enter the recovery code shown when you first set the PIN, then choose a new PIN.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = state.pin,
            onValueChange = onRecovery,
            label = { Text(stringResource(R.string.recover_code)) },
            singleLine = true,
            enabled = enabled,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth(),
        )
        PinSecretField(state.pinConfirm, onNewPin, "New PIN (4–8 digits)", enabled, ImeAction.Done, onSubmit)
        LockError(state.error)
        LockWorkingIndicator(state.working)
        Button(onClick = onSubmit, enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.recover_reset)) }
        TextButton(onClick = onBack, enabled = enabled) { Text(stringResource(R.string.settings_back)) }
    }
}
