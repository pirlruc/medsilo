package com.pirlruc.medsilo.domain.record.file

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Per-file key derivation. Nothing derived here is stored; the person's key slot is the only root. */
object AttachmentKeys {
    const val KEY_BYTES: Int = 32
    private const val HASH_BYTES: Int = 32
    private const val HMAC = "HmacSHA256"

    /**
     * `HKDF-SHA256(ikm = personKey, salt = file salt, info = "medsilo.attach.v1|personId|attachmentId")`, 32 bytes.
     * The caller zeroes the result when done.
     */
    fun derive(personKey: ByteArray, salt: ByteArray, personId: String, attachmentId: String): ByteArray =
        hkdf(personKey, salt, "medsilo.attach.v1|$personId|$attachmentId".toByteArray(Charsets.UTF_8), KEY_BYTES)

    /** RFC 5869 HKDF with SHA-256. An empty [salt] means a block of zeros, as the RFC says. */
    internal fun hkdf(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        val prk = hmac(if (salt.isEmpty()) ByteArray(HASH_BYTES) else salt, ikm)
        try {
            val out = ByteArray(length)
            var block = ByteArray(0)
            var written = 0
            var counter = 1
            while (written < length) {
                block = hmac(prk, block + info + byteArrayOf(counter.toByte()))
                val take = minOf(HASH_BYTES, length - written)
                block.copyInto(out, written, 0, take)
                written += take
                counter++
            }
            return out
        } finally {
            prk.fill(0)
        }
    }

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance(HMAC)
        mac.init(SecretKeySpec(key, HMAC))
        return mac.doFinal(data)
    }
}
