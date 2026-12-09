package com.pirlruc.medsilo.domain.lock

import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Authenticated encryption with associated data. A wrong key, AAD, or tampered blob opens to null. */
interface Aead {
    /** Seal [plain], binding [aad]. */
    fun seal(aad: ByteArray, plain: ByteArray): ByteArray

    /** Open [blob]; null when it is malformed, tampered, or [aad] differs. */
    fun open(aad: ByteArray, blob: ByteArray): ByteArray?
}

/**
 * AES-256-GCM with a provider-chosen IV, which a Keystore key requires.
 *
 * AAD is bound with `Cipher.updateAAD` and is not stored. Wire format:
 * `ivLen (1 byte) || iv || ciphertext+tag`.
 */
class AesGcmAead(private val key: SecretKey) : Aead {
    override fun seal(aad: ByteArray, plain: ByteArray): ByteArray {
        // nosemgrep: kotlin.lang.security.gcm-detection.gcm-detection
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(aad)
        val iv = cipher.iv
        return byteArrayOf(iv.size.toByte()) + iv + cipher.doFinal(plain)
    }

    override fun open(aad: ByteArray, blob: ByteArray): ByteArray? {
        val ivLength = if (blob.isEmpty()) -1 else blob[0].toInt() and 0xFF
        if (ivLength !in MIN_IV_BYTES..MAX_IV_BYTES || blob.size < 1 + ivLength + TAG_BYTES) return null
        return runCatching {
            // nosemgrep: kotlin.lang.security.gcm-detection.gcm-detection
            val cipher = Cipher.getInstance(TRANSFORMATION)
            // nosemgrep: kotlin.lang.security.gcm-detection.gcm-detection
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BYTES * 8, blob, 1, ivLength))
            cipher.updateAAD(aad)
            cipher.doFinal(blob, 1 + ivLength, blob.size - 1 - ivLength)
        }.getOrNull()
    }

    private companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val TAG_BYTES = 16
        const val MIN_IV_BYTES = 8
        const val MAX_IV_BYTES = 16
    }
}
