package com.pirlruc.medsilo.domain.record.file

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AttachmentFormatTest {
    private val salt = ByteArray(32) { (it + 1).toByte() }
    private val prefix = ByteArray(7) { (0x40 + it).toByte() }

    private fun header(): ByteArray = AttachmentFormat.Header(salt, prefix, Fixtures.ID).encode()

    @Test
    fun headerLayoutIsExact() {
        val bytes = header()
        assertEquals(61, bytes.size)
        assertArrayEquals(byteArrayOf(0x4D, 0x53, 0x41, 0x46), bytes.copyOfRange(0, 4))
        assertEquals(1, bytes[4].toInt())
        assertEquals(0, bytes[5].toInt())
        assertArrayEquals(salt, bytes.copyOfRange(6, 38))
        assertArrayEquals(prefix, bytes.copyOfRange(38, 45))
        val id = "123e4567e89b42d3a456426614174000".chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        assertArrayEquals(id, bytes.copyOfRange(45, 61))
    }

    @Test
    fun parseRoundTripsAndIgnoresTrailingBytes() {
        val parsed = checkNotNull(AttachmentFormat.parse(header() + ByteArray(9)))
        assertArrayEquals(salt, parsed.salt)
        assertArrayEquals(prefix, parsed.noncePrefix)
        assertEquals(Fixtures.ID, parsed.attachmentId)
        assertArrayEquals(header(), parsed.encode())
    }

    @Test
    fun parseRejectsShortBadMagicVersionAndFlags() {
        assertNotNull(AttachmentFormat.parse(header()))
        assertNull(AttachmentFormat.parse(header().copyOf(60)))
        assertNull(AttachmentFormat.parse(ByteArray(0)))
        assertNull(AttachmentFormat.parse(header().also { it[0] = 0x4E }))
        assertNull(AttachmentFormat.parse(header().also { it[4] = 2 }))
        assertNull(AttachmentFormat.parse(header().also { it[4] = 0 }))
        assertNull(AttachmentFormat.parse(header().also { it[5] = 1 }))
    }

    @Test
    fun cipherLengthMatchesTheSpecFormula() {
        assertEquals(61L + 16, AttachmentFormat.cipherLength(0))
        assertEquals(61L + 1 + 16, AttachmentFormat.cipherLength(1))
        assertEquals(61L + 65_536 + 16, AttachmentFormat.cipherLength(65_536))
        assertEquals(61L + 65_552 + 1 + 16, AttachmentFormat.cipherLength(65_537))
        assertEquals(61L + 65_552L * 2 + 65_536 + 16, AttachmentFormat.cipherLength(3L * 65_536))
        listOf(1L, 65_535L, 65_536L, 65_537L, 3L * 65_536, 50L * 1024 * 1024).forEach { p ->
            val spec = 61 + 65_552 * ((p - 1) / 65_536) + ((p - 1) % 65_536 + 1) + 16
            assertEquals(spec, AttachmentFormat.cipherLength(p))
        }
    }

    @Test
    fun chunkCountAndSizes() {
        assertEquals(1, AttachmentFormat.chunkCount(0))
        assertEquals(1, AttachmentFormat.chunkCount(65_536))
        assertEquals(2, AttachmentFormat.chunkCount(65_537))
        assertEquals(0, AttachmentFormat.chunkPlain(0, 0))
        assertEquals(65_536, AttachmentFormat.chunkPlain(65_536, 0))
        assertEquals(65_536, AttachmentFormat.chunkPlain(65_537, 0))
        assertEquals(1, AttachmentFormat.chunkPlain(65_537, 1))
    }

    @Test
    fun nonceIsPrefixCounterAndFinalFlag() {
        val middle = AttachmentFormat.nonce(prefix, 0x01020304L, false)
        assertArrayEquals(prefix + byteArrayOf(1, 2, 3, 4, 0), middle)
        assertEquals(1, AttachmentFormat.nonce(prefix, 0, true)[11].toInt())
    }

    @Test
    fun onlyCanonicalLowerCaseUuidsAreIds() {
        assertTrue(AttachmentFormat.isValidId(Fixtures.ID))
        assertFalse(AttachmentFormat.isValidId(Fixtures.ID.uppercase()))
        assertFalse(AttachmentFormat.isValidId("1-1-1-1-1"))
        assertFalse(AttachmentFormat.isValidId(""))
    }
}
