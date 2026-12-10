package com.pirlruc.medsilo.domain.record.file

import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.spec.SecretKeySpec

/** What was written: the plaintext size and its SHA-256 (a duplicate hint, never a key). */
class SealResult(val plainSize: Long, val sha256: ByteArray)

/** Writes the attachment file format. The caller owns both streams and removes a partial output on failure. */
object AttachmentSealer {
    /**
     * Encrypt [input] to [output] for [attachmentId] of [personId] under a key derived from [personKey].
     *
     * Throws [AttachmentTooLargeException] as soon as more than [maxPlain] bytes have been read, before
     * the offending chunk is written. [onChunk] runs before each chunk so a caller can check cancellation.
     */
    fun seal(
        personKey: ByteArray,
        personId: String,
        attachmentId: String,
        input: InputStream,
        output: OutputStream,
        maxPlain: Long = AttachmentFormat.MAX_PLAIN,
        random: SecureRandom = SecureRandom(),
        onChunk: () -> Unit = {},
    ): SealResult {
        if (!AttachmentFormat.isValidId(attachmentId)) throw AttachmentFormatException("Bad attachment id.")
        val salt = ByteArray(AttachmentFormat.SALT_BYTES).also(random::nextBytes)
        val prefix = ByteArray(AttachmentFormat.NONCE_PREFIX_BYTES).also(random::nextBytes)
        val aad = AttachmentFormat.Header(salt, prefix, attachmentId).encode()
        val fileKey = AttachmentKeys.derive(personKey, salt, personId, attachmentId)
        try {
            output.write(aad)
            return sealChunks(SecretKeySpec(fileKey, "AES"), prefix, aad, input, output, maxPlain, onChunk)
        } finally {
            fileKey.fill(0)
        }
    }

    private fun sealChunks(
        key: SecretKeySpec,
        prefix: ByteArray,
        aad: ByteArray,
        input: InputStream,
        output: OutputStream,
        maxPlain: Long,
        onChunk: () -> Unit,
    ): SealResult {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(AttachmentFormat.CHUNK_PLAIN)
        var carry = -1
        var index = 0L
        var total = 0L
        while (true) {
            onChunk()
            var filled = 0
            if (carry >= 0) buffer[filled++] = carry.toByte()
            filled += readFully(input, buffer, filled, buffer.size - filled)
            carry = if (filled == buffer.size) input.read() else -1
            val last = carry < 0
            total += filled
            if (total > maxPlain) throw AttachmentTooLargeException("Attachment is larger than the limit.")
            digest.update(buffer, 0, filled)
            output.write(ChunkCipher.seal(key, AttachmentFormat.nonce(prefix, index, last), aad, buffer, filled))
            if (last) break
            index++
        }
        buffer.fill(0)
        return SealResult(total, digest.digest())
    }
}
