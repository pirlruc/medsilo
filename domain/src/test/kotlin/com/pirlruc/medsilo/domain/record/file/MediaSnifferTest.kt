package com.pirlruc.medsilo.domain.record.file

import com.pirlruc.medsilo.domain.record.MediaType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class MediaSnifferTest {
    private fun heif(brand: String): ByteArray = byteArrayOf(0, 0, 0, 24) + "ftyp$brand".toByteArray() + ByteArray(8)

    @Test
    fun recognisesPdfJpegAndPng() {
        assertEquals(MediaType.PDF, MediaSniffer.sniff("%PDF-1.7\n".toByteArray()))
        assertEquals(MediaType.JPEG, MediaSniffer.sniff(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())))
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0)
        assertEquals(MediaType.PNG, MediaSniffer.sniff(png))
    }

    @Test
    fun heifNeedsABrandAndPermission() {
        listOf("heic", "heix", "mif1", "heim", "heis", "hevc", "hevx").forEach {
            assertEquals(MediaType.HEIF, MediaSniffer.sniff(heif(it)), it)
        }
        assertNull(MediaSniffer.sniff(heif("isom")))
        assertNull(MediaSniffer.sniff(heif("heic"), heifAllowed = false))
        assertNull(MediaSniffer.sniff(heif("heic").copyOf(11)))
        assertNull(MediaSniffer.sniff(byteArrayOf(0, 0, 0, 24) + "free".toByteArray() + "heic".toByteArray()))
    }

    @Test
    fun everythingElseIsRefused() {
        assertNull(MediaSniffer.sniff(ByteArray(0)))
        assertNull(MediaSniffer.sniff("%PDF".toByteArray()))
        assertNull(MediaSniffer.sniff("GIF89a".toByteArray()))
        assertNull(MediaSniffer.sniff(byteArrayOf(0x89.toByte(), 0x50, 0x4E)))
        assertNull(MediaSniffer.sniff(ByteArray(16)))
    }

    @Test
    fun peekLeavesTheStreamAtByteZero() {
        val bytes = "%PDF-1.4 and more".toByteArray()
        val stream = java.io.PushbackInputStream(java.io.ByteArrayInputStream(bytes), MediaSniffer.HEAD_BYTES)
        assertEquals(MediaType.PDF, MediaSniffer.peek(stream))
        assertEquals(bytes.toList(), stream.readBytes().toList())
        val empty = java.io.PushbackInputStream(java.io.ByteArrayInputStream(ByteArray(0)), MediaSniffer.HEAD_BYTES)
        assertNull(MediaSniffer.peek(empty))
    }
}
