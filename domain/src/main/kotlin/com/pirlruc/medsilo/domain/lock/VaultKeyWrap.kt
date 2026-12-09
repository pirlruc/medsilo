package com.pirlruc.medsilo.domain.lock

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Master-key wrap of one person's random database key.
 *
 * Layout: `version(1) | iv(12) | GCM(key)`, AAD `medsilo.vault.v1|<id>`. The person id is bound,
 * so a blob moved to another person's slot does not open.
 */
object VaultKeyWrap {
    const val VERSION: Int = 1
    private const val IV_BYTES: Int = 12
    private const val TAG_BYTES: Int = 16

    /** Wrap [key] for person [id] under [master]. */
    fun seal(master: ByteArray, id: String, key: ByteArray, random: SecureRandom = SecureRandom()): ByteArray {
        val iv = ByteArray(IV_BYTES).also { random.nextBytes(it) }
        return byteArrayOf(VERSION.toByte()) + iv + gcm(Cipher.ENCRYPT_MODE, master, id, iv, key)
    }

    /** Open [blob] for person [id]; null when [master] or [id] is wrong or the blob is unsupported or damaged. */
    fun open(master: ByteArray, id: String, blob: ByteArray): ByteArray? {
        if (blob.size < 1 + IV_BYTES + TAG_BYTES || blob[0].toInt() != VERSION) return null
        val iv = blob.copyOfRange(1, 1 + IV_BYTES)
        return runCatching { gcm(Cipher.DECRYPT_MODE, master, id, iv, blob.copyOfRange(1 + IV_BYTES, blob.size)) }.getOrNull()
    }

    private fun gcm(mode: Int, master: ByteArray, id: String, iv: ByteArray, input: ByteArray): ByteArray {
        // nosemgrep: kotlin.lang.security.gcm-detection.gcm-detection
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        // nosemgrep: kotlin.lang.security.gcm-detection.gcm-detection
        cipher.init(mode, SecretKeySpec(master, "AES"), GCMParameterSpec(TAG_BYTES * 8, iv))
        cipher.updateAAD("medsilo.vault.v1|$id".toByteArray())
        return cipher.doFinal(input)
    }
}
