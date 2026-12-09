package com.pirlruc.medsilo.ui.lock

import androidx.biometric.BiometricPrompt
import com.pirlruc.medsilo.data.security.KeystoreAesGcmKey
import java.security.GeneralSecurityException
import javax.crypto.Cipher

/**
 * UI-lock CryptoObject only. Success here does not unwrap SQLCipher
 * (FS-027: biometric never opens the records on a cold process).
 */
internal object BiometricSessionCipher {
    private const val KEY_NAME: String = "medsilo_biometric_ui"
    private const val TRANSFORMATION: String = "AES/GCM/NoPadding"
    private val confirmPayload: ByteArray = byteArrayOf(0x46, 0x53)

    fun cryptoObject(): BiometricPrompt.CryptoObject {
        // nosemgrep: kotlin.lang.security.gcm-detection.gcm-detection
        val cipher = Cipher.getInstance(TRANSFORMATION)
        try {
            cipher.init(Cipher.ENCRYPT_MODE, KeystoreAesGcmKey.getOrCreate(KEY_NAME))
        } catch (error: GeneralSecurityException) {
            if (!isStaleBiometricKey(error)) throw error
            KeystoreAesGcmKey.delete(KEY_NAME)
            cipher.init(Cipher.ENCRYPT_MODE, KeystoreAesGcmKey.getOrCreate(KEY_NAME))
        }
        return BiometricPrompt.CryptoObject(cipher)
    }

    fun confirm(result: BiometricPrompt.AuthenticationResult): Boolean {
        val cipher = result.cryptoObject?.cipher ?: return false
        return runCatching { cipher.doFinal(confirmPayload) }.isSuccess
    }
}
