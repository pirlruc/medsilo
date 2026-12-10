package com.pirlruc.medsilo.domain.record.file

import com.pirlruc.medsilo.domain.record.MediaType
import java.io.PushbackInputStream

/** Decides the file type from its first bytes. The picker's MIME type and the file name are never trusted. */
object MediaSniffer {
    /** Enough bytes for every signature below. */
    const val HEAD_BYTES: Int = 12
    private val PDF = "%PDF-".toByteArray(Charsets.US_ASCII)
    private val JPEG = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())
    private val PNG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private val FTYP = "ftyp".toByteArray(Charsets.US_ASCII)
    private val HEIF_BRANDS = listOf("heic", "heix", "mif1", "heim", "heis", "hevc", "hevx")
    private const val BRAND_OFFSET = 8

    /** The type of [head] (the first bytes of a file), or null when it is not an allowed type. HEIF needs [heifAllowed] (API 28+). */
    fun sniff(head: ByteArray, heifAllowed: Boolean = true): MediaType? = when {
        startsWith(head, 0, PDF) -> MediaType.PDF
        startsWith(head, 0, JPEG) -> MediaType.JPEG
        startsWith(head, 0, PNG) -> MediaType.PNG
        heifAllowed && isHeif(head) -> MediaType.HEIF
        else -> null
    }

    /** Sniff the start of [input] and push the bytes back, so the next read still starts at byte 0. */
    fun peek(input: PushbackInputStream, heifAllowed: Boolean = true): MediaType? {
        val head = ByteArray(HEAD_BYTES)
        val read = readFully(input, head, 0, head.size)
        input.unread(head, 0, read)
        return sniff(head.copyOf(read), heifAllowed)
    }

    private fun isHeif(head: ByteArray): Boolean {
        if (head.size < HEAD_BYTES || !startsWith(head, 4, FTYP)) return false
        return String(head, BRAND_OFFSET, FTYP.size, Charsets.US_ASCII) in HEIF_BRANDS
    }

    private fun startsWith(head: ByteArray, offset: Int, prefix: ByteArray): Boolean =
        head.size >= offset + prefix.size && prefix.indices.all { head[offset + it] == prefix[it] }
}
