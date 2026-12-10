package com.pirlruc.medsilo.domain.record.file

import java.io.IOException
import java.io.InputStream
import javax.crypto.spec.SecretKeySpec

/**
 * Plaintext view of an encrypted attachment. Every failure is an [IOException]: a wrong key or
 * person, a file moved to another record, truncation, appended bytes, a reordered chunk, or a
 * flipped bit. Bytes of a chunk are released only after its tag verifies. [close] zeroes the key.
 */
class DecryptingInputStream private constructor(
    private val source: InputStream,
    private val fileKey: ByteArray,
    private val prefix: ByteArray,
    private val aad: ByteArray,
    private val plainSize: Long,
    private val onChunk: () -> Unit,
) : InputStream() {
    private val key = SecretKeySpec(fileKey, "AES")
    private val chunks = AttachmentFormat.chunkCount(plainSize)
    private val sealed = ByteArray(AttachmentFormat.CHUNK_CIPHER)
    private var chunk = ByteArray(0)
    private var position = 0
    private var index = 0L
    private var closed = false

    override fun read(): Int {
        val one = ByteArray(1)
        return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and BYTE_MASK
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (closed) throw IOException("Stream is closed.")
        if (off < 0 || len < 0 || len > b.size - off) throw IndexOutOfBoundsException("Range outside the buffer.")
        if (len == 0) return 0
        if (position == chunk.size && !fill()) return -1
        val n = minOf(len, chunk.size - position)
        chunk.copyInto(b, off, position, position + n)
        position += n
        return n
    }

    override fun available(): Int = if (closed) 0 else chunk.size - position

    override fun close() {
        if (closed) return
        closed = true
        fileKey.fill(0)
        chunk.fill(0)
        source.close()
    }

    /** Decrypt the next chunk. False at the end of a file that had nothing more to give. */
    private fun fill(): Boolean {
        if (index >= chunks) return false
        onChunk()
        val length = AttachmentFormat.chunkPlain(plainSize, index) + AttachmentFormat.TAG_BYTES
        if (readFully(source, sealed, 0, length) != length) throw AttachmentFormatException("Attachment file is truncated.")
        val last = index == chunks - 1
        chunk.fill(0)
        chunk = ChunkCipher.open(key, AttachmentFormat.nonce(prefix, index, last), aad, sealed, length)
            ?: throw AttachmentFormatException("Attachment chunk failed authentication.")
        position = 0
        index++
        if (last && source.read() >= 0) throw AttachmentFormatException("Attachment file has trailing bytes.")
        return chunk.isNotEmpty()
    }

    companion object {
        private const val BYTE_MASK = 0xFF

        /**
         * Open [source], which holds a whole attachment file of [cipherLength] bytes with [plainSize] bytes of
         * plaintext (the row's size). Checks the header, the id, and both sizes before any decryption.
         * Closes [source] when it throws. [onChunk] runs before each chunk is decrypted.
         */
        fun open(
            personKey: ByteArray,
            personId: String,
            attachmentId: String,
            source: InputStream,
            cipherLength: Long,
            plainSize: Long,
            onChunk: () -> Unit = {},
        ): DecryptingInputStream {
            var opened: DecryptingInputStream? = null
            try {
                opened = create(personKey, personId, attachmentId, source, cipherLength, plainSize, onChunk)
                return opened
            } finally {
                if (opened == null) source.close()
            }
        }

        private fun create(
            personKey: ByteArray,
            personId: String,
            attachmentId: String,
            source: InputStream,
            cipherLength: Long,
            plainSize: Long,
            onChunk: () -> Unit,
        ): DecryptingInputStream {
            if (plainSize !in 0..AttachmentFormat.MAX_PLAIN || cipherLength != AttachmentFormat.cipherLength(plainSize)) {
                throw AttachmentFormatException("Attachment size does not match its record.")
            }
            val head = ByteArray(AttachmentFormat.HEADER_BYTES)
            if (readFully(source, head, 0, head.size) != head.size) throw AttachmentFormatException("Attachment header is short.")
            val header = AttachmentFormat.parse(head)
            if (header?.attachmentId != attachmentId) throw AttachmentFormatException("Attachment header is not valid here.")
            val fileKey = AttachmentKeys.derive(personKey, header.salt, personId, attachmentId)
            return DecryptingInputStream(source, fileKey, header.noncePrefix, head, plainSize, onChunk)
        }
    }
}
