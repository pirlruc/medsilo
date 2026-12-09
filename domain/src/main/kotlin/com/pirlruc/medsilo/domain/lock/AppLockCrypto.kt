package com.pirlruc.medsilo.domain.lock

import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * PIN and recovery-code rules for the on-device app lock.
 *
 * Neither secret is stored or hashed. Each one derives a wrapping key (PBKDF2-HMAC-SHA256,
 * [ITERATIONS] rounds) that seals the app master key in [SecretWrap]; a successful GCM open is
 * the check. The recovery code is shown once at setup and later resets the PIN.
 */
object AppLockCrypto {
    const val PIN_MIN_LENGTH: Int = 4
    const val PIN_MAX_LENGTH: Int = 8
    const val ITERATIONS: Int = 210_000
    const val KEY_LENGTH_BITS: Int = 256
    const val RECOVERY_BYTES: Int = 16

    /** Grouped uppercase hex recovery code (16 bytes). */
    fun generateRecoveryCode(random: SecureRandom = SecureRandom()): String {
        val raw = ByteArray(RECOVERY_BYTES).also { random.nextBytes(it) }
        return try {
            toHex(raw).chunked(4).joinToString("-").uppercase()
        } finally {
            raw.fill(0)
        }
    }

    /** True when [pin] is 4–8 digits. */
    fun pinOk(pin: String): Boolean = pin.length in PIN_MIN_LENGTH..PIN_MAX_LENGTH && pin.all { it.isDigit() }

    /** PBKDF2-HMAC-SHA256 key of [secret] with [salt] and [iterations] rounds. */
    fun deriveKey(secret: String, salt: ByteArray, iterations: Int): ByteArray {
        val chars = secret.toCharArray()
        val spec = PBEKeySpec(chars, salt, iterations, KEY_LENGTH_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
            chars.fill('\u0000')
        }
    }

    /** Strips grouping punctuation so typed recovery codes still match. */
    fun normalizeRecovery(raw: String): String = raw.filter { it.isLetterOrDigit() }.uppercase()

    /** Lowercase hex encoding. */
    fun toHex(bytes: ByteArray): String = bytes.joinToString("") { byte -> "%02x".format(byte) }
}
