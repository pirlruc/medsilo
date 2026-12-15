package com.pirlruc.medsilo.ui.lock

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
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

/**
 * The fixed explanation shown instead of setup and unlock. It has no action: nothing here resets, deletes or continues.
 * It does not use [LockScrim], whose click handler would make TalkBack read the screen as one button; no content is
 * composed behind a blocked install.
 */
@Composable
internal fun BlockedOverlay(reason: InstallState) {
    val text = if (reason == InstallState.OLD_INSTALL) OldInstallText else KeysLostText
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).testTag("blocked_screen")) {
        LockScreenColumn {
            MedSiloBrand()
            Text(
                stringResource(text.title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { heading() },
            )
            text.paragraphs.forEach { Text(stringResource(it), style = MaterialTheme.typography.bodyLarge) }
        }
    }
}

/** A heading and short paragraphs, one string each, so TalkBack stops at every paragraph. */
private class BlockedText(@param:StringRes val title: Int, val paragraphs: List<Int>)

private val OldInstallText = BlockedText(
    R.string.blocked_old_install_title,
    listOf(R.string.blocked_old_install_cause, R.string.blocked_old_install_kept, R.string.blocked_old_install_uninstall),
)

private val KeysLostText = BlockedText(
    R.string.blocked_keys_lost_title,
    listOf(
        R.string.blocked_keys_lost_cause,
        R.string.blocked_keys_lost_kept,
        R.string.blocked_keys_lost_restart,
        R.string.blocked_keys_lost_uninstall,
    ),
)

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
