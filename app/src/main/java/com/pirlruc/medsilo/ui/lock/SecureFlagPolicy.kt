package com.pirlruc.medsilo.ui.lock

import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.window.SecureFlagPolicy as ComposeSecureFlagPolicy

/** Keeps FLAG_SECURE on dialog windows that draw record or PIN text. */
object SecureFlagPolicy {
    /**
     * Dialog properties whose window always has FLAG_SECURE, whatever the activity's window has (ANDROID-SEC-003).
     * Compose re-applies a dialog's own policy each time the dialog recomposes, so [SecureOn] alone holds only while the
     * activity is secure too; these properties hold on their own.
     */
    val dialog: DialogProperties = DialogProperties(securePolicy = ComposeSecureFlagPolicy.SecureOn)

    @Composable
    fun SecureOn() {
        val view = LocalView.current
        DisposableEffect(view) {
            val window = (view.parent as? DialogWindowProvider)?.window
            window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            onDispose { }
        }
    }
}
