package com.pirlruc.medsilo.ui.lock

import androidx.activity.compose.LocalActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.pirlruc.medsilo.R
import javax.crypto.Cipher

internal const val BIOMETRIC_PIN_FALLBACK: String = "PIN_FALLBACK"

internal fun biometricAvailable(activity: FragmentActivity): Boolean {
    val manager = BiometricManager.from(activity)
    return manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) ==
        BiometricManager.BIOMETRIC_SUCCESS
}

@Composable
internal fun rememberHostActivity(): FragmentActivity? = LocalActivity.current as? FragmentActivity

/** Prompt result sink. [onError] gets [BIOMETRIC_PIN_FALLBACK] when the user chose the PIN. */
internal class PromptSink(val onSuccess: (Cipher?) -> Unit, val onError: (String) -> Unit, val onClosed: () -> Unit)

@Composable
internal fun rememberBiometricPrompt(prepare: () -> Cipher?, sink: PromptSink): () -> Unit {
    val activity = rememberHostActivity()
    val unlockTitle = stringResource(R.string.bio_unlock_title)
    val usePin = stringResource(R.string.bio_use_pin)
    val unavailable = stringResource(R.string.bio_unavailable)
    val prompt = remember(activity, sink) {
        activity?.let { BiometricPrompt(it, ContextCompat.getMainExecutor(it), biometricCallback(sink)) }
    }
    return launchPrompt@{
        val host = prompt
        val cipher = if (host == null) null else prepare()
        if (host == null) {
            sink.onError(unavailable)
        } else if (cipher != null) {
            host.authenticate(
                BiometricPrompt.PromptInfo.Builder()
                    .setTitle(unlockTitle)
                    .setNegativeButtonText(usePin)
                    .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
                    .build(),
                BiometricPrompt.CryptoObject(cipher),
            )
        }
    }
}

internal fun biometricCallback(sink: PromptSink): BiometricPrompt.AuthenticationCallback =
    object : BiometricPrompt.AuthenticationCallback() {
        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
            sink.onClosed()
            sink.onSuccess(result.cryptoObject?.cipher)
        }

        override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
            sink.onClosed()
            val userChoseOther = errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON || errorCode == BiometricPrompt.ERROR_USER_CANCELED
            sink.onError(if (userChoseOther) BIOMETRIC_PIN_FALLBACK else errString.toString())
        }
    }
