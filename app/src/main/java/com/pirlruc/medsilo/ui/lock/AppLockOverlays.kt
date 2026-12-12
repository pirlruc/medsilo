package com.pirlruc.medsilo.ui.lock

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.domain.person.InstallState

@Composable
internal fun LockChromeLayer(state: LockUiState, viewModel: LockViewModel, prompt: () -> Unit) {
    when {
        state.blocked != null -> BlockedOverlay(state.blocked)
        !state.setupComplete ->
            LockSetupScreen(
                state = state,
                onPin = viewModel::setPin,
                onConfirm = viewModel::setPinConfirm,
                onSaved = viewModel::setRecoveryConfirm,
                onBiometric = viewModel::setBiometric,
                onContinue = viewModel::completeSetup,
            )
        !state.unlocked && state.recovering -> RecoveringOverlay(state, viewModel)
        !state.unlocked || state.pendingBiometricSeal -> UnlockOverlay(state, viewModel, prompt)
    }
}

/** Plain explanation shown instead of setup and unlock. The visual design is `ui-designer`'s; the wording is fixed. */
@Composable
internal fun BlockedOverlay(reason: InstallState) {
    LockScrim {
        Column(Modifier.fillMaxSize().padding(24.dp).testTag("blocked_screen"), verticalArrangement = Arrangement.Center) {
            Text(
                stringResource(if (reason == InstallState.OLD_INSTALL) R.string.blocked_old_install else R.string.blocked_keys_lost),
                style = MaterialTheme.typography.bodyLarge,
            )
        }
    }
}

@Composable
internal fun RecoveringOverlay(state: LockUiState, viewModel: LockViewModel) {
    LockScrim {
        RecoverPinScreen(
            state = state,
            onRecovery = viewModel::setRecoveryTyped,
            onNewPin = viewModel::setPinConfirm,
            onSubmit = viewModel::recoverAndResetPin,
            onBack = { viewModel.showRecover(false) },
        )
    }
}

@Composable
internal fun UnlockOverlay(state: LockUiState, viewModel: LockViewModel, prompt: () -> Unit) {
    LockScrim {
        UnlockScreen(
            state = state,
            onPin = viewModel::setPin,
            onUnlock = viewModel::unlockWithPin,
            onBiometric = {
                viewModel.setBiometricPromptActive(true)
                prompt()
            },
            onForgot = { viewModel.showRecover(true) },
            onPinFallback = {
                if (state.pendingBiometricSeal) viewModel.cancelBiometricSeal() else viewModel.showPinFallback()
            },
        )
    }
}

@Composable
internal fun LockScrim(content: @Composable () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .clickable(interactionSource = interaction, indication = null, onClick = {}),
    ) {
        content()
    }
}

internal fun Modifier.hiddenFromA11y(visibleToA11y: Boolean): Modifier = if (visibleToA11y) this else semantics { hideFromAccessibility() }

@Composable
internal fun PickerPrivacyCover() {
    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .semantics { hideFromAccessibility() },
    )
}
