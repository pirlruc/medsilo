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

internal const val BIOMETRIC_PIN_FALLBACK: String = "PIN_FALLBACK"

internal fun biometricAvailable(activity: FragmentActivity): Boolean {
    val manager = BiometricManager.from(activity)
    return manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) ==
        BiometricManager.BIOMETRIC_SUCCESS
}

@Composable
internal fun rememberHostActivity(): FragmentActivity? = LocalActivity.current as? FragmentActivity

internal enum class BiometricCryptoMode {
    SEAL,
    UNWRAP,
    CONFIRM,
}

@Composable
internal fun rememberBiometricPrompt(
    mode: () -> BiometricCryptoMode,
    wrapBlob: () -> ByteArray?,
    personId: () -> String,
    onResult: (BiometricPrompt.AuthenticationResult) -> Unit,
    onError: (String) -> Unit,
    onClosed: () -> Unit,
): () -> Unit {
    val activity = rememberHostActivity()
    val unlockTitle = stringResource(R.string.bio_unlock_title)
    val usePin = stringResource(R.string.bio_use_pin)
    val unavailable = stringResource(R.string.bio_unavailable)
    val failed = stringResource(R.string.bio_failed)
    val executor = remember(activity) { activity?.let { ContextCompat.getMainExecutor(it) } }
    val prompt = remember(activity, executor, onResult, onError, onClosed) {
        if (activity == null || executor == null) {
            null
        } else {
            BiometricPrompt(activity, executor, biometricCallback(onResult, onError, onClosed))
        }
    }
    return launchPrompt@{
        val host = prompt
        if (host == null) {
            onError(unavailable)
            return@launchPrompt
        }
        val crypto = runCatching { cryptoFor(mode(), wrapBlob(), personId()) }.getOrElse { error ->
            onError(error.message ?: failed)
            return@launchPrompt
        }
        val started =
            runCatching {
                host.authenticate(
                    BiometricPrompt.PromptInfo.Builder()
                        .setTitle(unlockTitle)
                        .setNegativeButtonText(usePin)
                        .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
                        .build(),
                    crypto,
                )
            }
        if (started.isFailure) {
            onError(started.exceptionOrNull()?.message ?: failed)
        }
    }
}

private fun cryptoFor(mode: BiometricCryptoMode, blob: ByteArray?, personId: String): BiometricPrompt.CryptoObject = when (mode) {
    BiometricCryptoMode.SEAL -> BiometricKeyWrap.encryptObject(personId)
    BiometricCryptoMode.UNWRAP -> BiometricKeyWrap.decryptObject(blob ?: error("Biometric wrap is missing."), personId)
    BiometricCryptoMode.CONFIRM -> BiometricSessionCipher.cryptoObject()
}

private fun biometricCallback(
    onResult: (BiometricPrompt.AuthenticationResult) -> Unit,
    onError: (String) -> Unit,
    onClosed: () -> Unit,
): BiometricPrompt.AuthenticationCallback = object : BiometricPrompt.AuthenticationCallback() {
    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
        onClosed()
        onResult(result)
    }

    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
        onClosed()
        if (errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON &&
            errorCode != BiometricPrompt.ERROR_USER_CANCELED
        ) {
            onError(errString.toString())
        } else {
            onError(BIOMETRIC_PIN_FALLBACK)
        }
    }
}
