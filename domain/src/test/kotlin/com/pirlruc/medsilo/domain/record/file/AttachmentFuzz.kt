package com.pirlruc.medsilo.domain.record.file

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.OutputStream

/**
 * Jazzer entry for attachment files, which come from disk. Whatever the bytes and whatever size the
 * row claims, parsing and decrypting may only fail with an [IOException]; random bytes must never
 * authenticate; and a genuine file must still round-trip.
 */
class AttachmentFuzz {
    companion object {
        private val key = ByteArray(AttachmentKeys.KEY_BYTES) { it.toByte() }
        private const val ID = "123e4567-e89b-42d3-a456-426614174000"
        private const val SIZE_BYTES = 3

        @JvmStatic
        fun fuzzerTestOneInput(data: ByteArray) {
            AttachmentFormat.parse(data)
            val claimed = if (data.size >= SIZE_BYTES) {
                ((data[0].toInt() and 0xFF) shl 16 or ((data[1].toInt() and 0xFF) shl 8) or (data[2].toInt() and 0xFF)).toLong()
            } else {
                0L
            }
            val cipherLength = if (data.size % 2 == 0) data.size.toLong() else AttachmentFormat.cipherLength(claimed)
            try {
                DecryptingInputStream.open(key, "default", ID, ByteArrayInputStream(data), cipherLength, claimed).use { it.transferTo(OutputStream.nullOutputStream()) }
                error("random bytes authenticated")
            } catch (_: IOException) {
                // The only allowed failure.
            }
            val out = java.io.ByteArrayOutputStream()
            AttachmentSealer.seal(key, "default", ID, ByteArrayInputStream(data), out)
            val back = DecryptingInputStream.open(key, "default", ID, ByteArrayInputStream(out.toByteArray()), out.size().toLong(), data.size.toLong())
            check(back.use { it.readBytes() }.contentEquals(data)) { "round trip changed the bytes" }
        }
    }
}
