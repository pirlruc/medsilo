package androidx.biometric

/** The result constructor is package-private; tests build a result without a crypto object here. */
internal fun resultWithoutCrypto(): BiometricPrompt.AuthenticationResult = BiometricPrompt.AuthenticationResult(null, BiometricPrompt.AUTHENTICATION_RESULT_TYPE_BIOMETRIC)
