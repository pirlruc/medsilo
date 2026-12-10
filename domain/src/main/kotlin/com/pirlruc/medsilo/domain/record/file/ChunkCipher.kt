package com.pirlruc.medsilo.domain.record.file

import java.security.GeneralSecurityException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** AES-256-GCM for one chunk. Each call uses a nonce the caller built from the chunk counter, so none repeats under one key. */
internal object ChunkCipher {
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    fun seal(key: SecretKeySpec, nonce: ByteArray, aad: ByteArray, plain: ByteArray, length: Int): ByteArray {
        // nosemgrep: kotlin.lang.security.gcm-detection.gcm-detection
        val cipher = Cipher.getInstance(TRANSFORMATION)
        // nosemgrep: kotlin.lang.security.gcm-detection.gcm-detection
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(AttachmentFormat.TAG_BYTES * 8, nonce))
        cipher.updateAAD(aad)
        return cipher.doFinal(plain, 0, length)
    }

    /** The plaintext, or null when the tag does not verify. */
    fun open(key: SecretKeySpec, nonce: ByteArray, aad: ByteArray, sealed: ByteArray, length: Int): ByteArray? = try {
        // nosemgrep: kotlin.lang.security.gcm-detection.gcm-detection
        val cipher = Cipher.getInstance(TRANSFORMATION)
        // nosemgrep: kotlin.lang.security.gcm-detection.gcm-detection
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(AttachmentFormat.TAG_BYTES * 8, nonce))
        cipher.updateAAD(aad)
        cipher.doFinal(sealed, 0, length)
    } catch (_: GeneralSecurityException) {
        null
    }
}
