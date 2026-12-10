package com.pirlruc.medsilo.domain.record.file

import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.util.UUID

/** The bytes cannot be a valid attachment file for this person and record. Never carries file content. */
class AttachmentFormatException(message: String) : IOException(message)

/** The plaintext is larger than the allowed limit. */
class AttachmentTooLargeException(message: String) : IOException(message)

/**
 * On-disk layout of an encrypted attachment, version 1.
 *
 * A 61-byte header (`MSAF`, version, flags, salt, nonce prefix, attachment UUID) is followed by
 * STREAM chunks: 64 KiB of plaintext each, sealed with AES-256-GCM. The nonce is the 7-byte
 * prefix, a big-endian chunk counter, and a final flag, so a dropped, repeated, reordered, or
 * truncated chunk fails. Every chunk's AAD is the whole header.
 */
object AttachmentFormat {
    const val VERSION: Int = 1
    const val HEADER_BYTES: Int = 61
    const val SALT_BYTES: Int = 32
    const val NONCE_PREFIX_BYTES: Int = 7
    const val ID_BYTES: Int = 16
    const val CHUNK_PLAIN: Int = 65_536
    const val TAG_BYTES: Int = 16
    const val CHUNK_CIPHER: Int = CHUNK_PLAIN + TAG_BYTES
    const val MAX_PLAIN: Long = 50L * 1024 * 1024
    internal const val NONCE_BYTES: Int = 12
    private const val FLAGS_OFFSET: Int = 5
    private const val SALT_OFFSET: Int = 6
    private const val PREFIX_OFFSET: Int = SALT_OFFSET + SALT_BYTES
    private const val ID_OFFSET: Int = PREFIX_OFFSET + NONCE_PREFIX_BYTES
    private val MAGIC = byteArrayOf(0x4D, 0x53, 0x41, 0x46)

    /** The parsed header. [attachmentId] is the canonical lower-case UUID. */
    class Header internal constructor(val salt: ByteArray, val noncePrefix: ByteArray, val attachmentId: String) {
        /** The 61 header bytes, which are also the AAD of every chunk. */
        fun encode(): ByteArray {
            val out = ByteBuffer.allocate(HEADER_BYTES)
            out.put(MAGIC).put(VERSION.toByte()).put(0.toByte()).put(salt).put(noncePrefix)
            val id = UUID.fromString(attachmentId)
            out.putLong(id.mostSignificantBits).putLong(id.leastSignificantBits)
            return out.array()
        }
    }

    /** Parse the first [HEADER_BYTES] of [bytes]; null for a short header, bad magic, unknown version, or non-zero flags. */
    fun parse(bytes: ByteArray): Header? {
        if (bytes.size < HEADER_BYTES || !bytes.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) return null
        if (bytes[MAGIC.size].toInt() != VERSION || bytes[FLAGS_OFFSET].toInt() != 0) return null
        val id = ByteBuffer.wrap(bytes, ID_OFFSET, ID_BYTES)
        return Header(
            bytes.copyOfRange(SALT_OFFSET, PREFIX_OFFSET),
            bytes.copyOfRange(PREFIX_OFFSET, ID_OFFSET),
            UUID(id.long, id.long).toString(),
        )
    }

    /** True when [id] is a canonical lower-case UUID, the only form a header can carry. */
    fun isValidId(id: String): Boolean = runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false)

    /** Number of chunks for [plain] bytes. An empty file still has one (empty) chunk. */
    fun chunkCount(plain: Long): Long = if (plain == 0L) 1L else (plain - 1) / CHUNK_PLAIN + 1

    /** Exact size of the file that holds [plain] plaintext bytes. */
    fun cipherLength(plain: Long): Long = HEADER_BYTES + plain + chunkCount(plain) * TAG_BYTES

    /** Plaintext bytes in chunk [index] of a file with [plain] bytes: full except the last. */
    fun chunkPlain(plain: Long, index: Long): Int =
        if (index < chunkCount(plain) - 1) CHUNK_PLAIN else (plain - index * CHUNK_PLAIN).toInt()

    /** The 12-byte GCM nonce: prefix, 32-bit chunk counter, final flag. */
    fun nonce(prefix: ByteArray, index: Long, last: Boolean): ByteArray =
        ByteBuffer.allocate(NONCE_BYTES).put(prefix).putInt(index.toInt()).put((if (last) 1 else 0).toByte()).array()
}

/** Reads up to [length] bytes into [buffer] at [from], stopping early only at the end of [input]; returns the count. */
internal fun readFully(input: InputStream, buffer: ByteArray, from: Int, length: Int): Int {
    var filled = 0
    while (filled < length) {
        val n = input.read(buffer, from + filled, length - filled)
        if (n < 0) break
        filled += n
    }
    return filled
}
