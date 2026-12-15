package com.pirlruc.medsilo.ui.lock

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

@Composable
internal fun biometricLauncher(viewModel: LockViewModel): () -> Unit {
    val sink = remember(viewModel) {
        PromptSink(
            onSuccess = viewModel::onBiometricSuccess,
            onError = { message -> onBiometricError(viewModel, message) },
            onClosed = { viewModel.setBiometricPromptActive(false) },
        )
    }
    val raw = rememberBiometricPrompt(prepare = viewModel::prepareBiometric, sink = sink)
    return {
        viewModel.setBiometricPromptActive(true)
        raw()
    }
}

@Composable
internal fun AutoBiometricPrompt(state: LockUiState, prompt: () -> Unit) {
    var prompted by remember { mutableStateOf(false) }
    val shouldPrompt = shouldAutoPrompt(state)
    LaunchedEffect(shouldPrompt) {
        if (!shouldPrompt) {
            prompted = false
        } else if (!prompted) {
            prompted = true
            prompt()
        }
    }
}

internal fun shouldAutoPrompt(state: LockUiState): Boolean {
    if (state.blocked != null || !state.biometric || !state.biometricAvailable || state.working) return false
    if (state.pendingBiometricSeal) return true
    return state.setupComplete && !state.unlocked && !state.recovering && !state.pinFallback
}

internal fun onBiometricError(viewModel: LockViewModel, message: String) {
    viewModel.setBiometricPromptActive(false)
    if (message == BIOMETRIC_PIN_FALLBACK) viewModel.showPinFallback() else viewModel.setError(message)
    if (viewModel.state.value.pendingBiometricSeal) viewModel.cancelBiometricSeal()
}
