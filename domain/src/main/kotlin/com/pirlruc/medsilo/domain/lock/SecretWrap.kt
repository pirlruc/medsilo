package com.pirlruc.medsilo.domain.lock

import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Which user secret wraps the master key. The purpose is part of the AAD, so slots cannot be swapped. */
enum class Purpose(internal val label: String) {
    PIN("medsilo.pin"),
    RECOVERY("medsilo.recovery"),
}

/**
 * PIN or recovery-code wrap of the app master key.
 *
 * Layout: `version(1) | kdf(1) | iterations u32 | salt(16) | iv(12) | GCM(key)`.
 * The wrapping key is PBKDF2-HMAC-SHA256 of the secret. The header and the purpose label are the
 * AAD. A successful open is the PIN check. Wrong secrets, truncation, an unknown version or KDF,
 * and an iteration count outside [MIN_ITERATIONS]..[MAX_ITERATIONS] all open to null before any
 * key derivation, so a crafted blob cannot burn CPU.
 */
object SecretWrap {
    const val VERSION: Int = 1
    const val KDF_PBKDF2_SHA256: Int = 1
    const val MIN_ITERATIONS: Int = AppLockCrypto.ITERATIONS
    const val MAX_ITERATIONS: Int = 1_000_000
    const val KEY_BYTES: Int = 32
    internal const val SALT_BYTES: Int = 16
    internal const val IV_BYTES: Int = 12
    private const val HEADER_BYTES: Int = 2 + 4 + SALT_BYTES
    private const val TAG_BYTES: Int = 16
    private const val MIN_BLOB: Int = HEADER_BYTES + IV_BYTES + KEY_BYTES + TAG_BYTES

    /** Wrap [key] under a key derived from [secret]. */
    fun seal(secret: String, purpose: Purpose, key: ByteArray, random: SecureRandom = SecureRandom()): ByteArray {
        require(key.size == KEY_BYTES) { "Master key must be $KEY_BYTES bytes." }
        val salt = ByteArray(SALT_BYTES).also { random.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { random.nextBytes(it) }
        val header = ByteBuffer.allocate(HEADER_BYTES)
            .put(VERSION.toByte())
            .put(KDF_PBKDF2_SHA256.toByte())
            .putInt(MIN_ITERATIONS)
            .put(salt)
            .array()
        return header + iv + gcm(Cipher.ENCRYPT_MODE, secret, purpose, header, iv, key)
    }

    /** True when [blob] has a format this build can open. Unknown versions are not counted as wrong secrets. */
    fun supports(blob: ByteArray): Boolean {
        if (blob.size < MIN_BLOB || blob[0].toInt() != VERSION || blob[1].toInt() != KDF_PBKDF2_SHA256) return false
        return ByteBuffer.wrap(blob, 2, 4).int in MIN_ITERATIONS..MAX_ITERATIONS
    }

    /** Open [blob] with [secret]; null when the secret is wrong or the blob is unsupported or damaged. */
    fun open(secret: String, purpose: Purpose, blob: ByteArray): ByteArray? {
        if (!supports(blob)) return null
        val header = blob.copyOfRange(0, HEADER_BYTES)
        val iv = blob.copyOfRange(HEADER_BYTES, HEADER_BYTES + IV_BYTES)
        val body = blob.copyOfRange(HEADER_BYTES + IV_BYTES, blob.size)
        return runCatching { gcm(Cipher.DECRYPT_MODE, secret, purpose, header, iv, body) }.getOrNull()
    }

    private fun gcm(mode: Int, secret: String, purpose: Purpose, header: ByteArray, iv: ByteArray, input: ByteArray): ByteArray {
        val salt = header.copyOfRange(HEADER_BYTES - SALT_BYTES, HEADER_BYTES)
        val iterations = ByteBuffer.wrap(header, 2, 4).int
        val derived = AppLockCrypto.deriveKey(secret, salt, iterations)
        try {
            // nosemgrep: kotlin.lang.security.gcm-detection.gcm-detection
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            // nosemgrep: kotlin.lang.security.gcm-detection.gcm-detection
            cipher.init(mode, SecretKeySpec(derived, "AES"), GCMParameterSpec(TAG_BYTES * 8, iv))
            cipher.updateAAD(header + purpose.label.toByteArray())
            return cipher.doFinal(input)
        } finally {
            derived.fill(0)
        }
    }
}
