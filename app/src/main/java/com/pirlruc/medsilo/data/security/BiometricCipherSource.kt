package com.pirlruc.medsilo.data.security

import android.security.keystore.KeyPermanentlyInvalidatedException
import com.pirlruc.medsilo.BuildConfig
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec

/** Source of GCM ciphers bound to the biometric Keystore key. */
interface BiometricCipherSource {
    /** Encrypt-mode cipher with a provider-generated IV. */
    fun encrypt(): Cipher

    /** Decrypt-mode cipher for [iv]. */
    fun decrypt(iv: ByteArray): Cipher

    /** Remove the key. */
    fun delete()
}

/**
 * The only class that touches the Keystore for biometrics. The key needs BIOMETRIC_STRONG on every
 * use and is invalidated by a new enrollment; the alias is per build type.
 */
internal class KeystoreBiometricCipherSource(debug: Boolean = BuildConfig.DEBUG) : BiometricCipherSource {
    private val alias: String = "com.pirlruc.medsilo.bio_master." + if (debug) "debug" else "release"

    override fun encrypt(): Cipher {
        // nosemgrep: kotlin.lang.security.gcm-detection.gcm-detection
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, KeystoreAesGcmKey.getOrCreate(alias))
        return cipher
    }

    override fun decrypt(iv: ByteArray): Cipher {
        val key = KeystoreAesGcmKey.find(alias) ?: throw KeyPermanentlyInvalidatedException("Biometric key is missing.")
        // nosemgrep: kotlin.lang.security.gcm-detection.gcm-detection
        val cipher = Cipher.getInstance(TRANSFORMATION)
        // nosemgrep: kotlin.lang.security.gcm-detection.gcm-detection
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        return cipher
    }

    override fun delete() = KeystoreAesGcmKey.delete(alias)

    private companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val TAG_BITS = 128
    }
}
