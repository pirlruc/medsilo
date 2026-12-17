package com.pirlruc.medsilo.ui.lock

/** Callbacks of [SecuritySettingsCard], grouped so the card keeps a small parameter list. */
class SecurityActions(
    val onToggleBiometric: () -> Unit,
    val onRotateRecovery: () -> Unit,
    val onRetryRotate: () -> Unit,
    val onChangePin: () -> Unit,
    val onDismissRecovery: () -> Unit,
    val onConfirm: () -> Unit,
    val onCancel: () -> Unit,
    val onPin: (String) -> Unit,
    val onNewPin: (String) -> Unit,
)
