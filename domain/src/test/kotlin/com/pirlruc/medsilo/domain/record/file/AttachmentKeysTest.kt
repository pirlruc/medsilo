package com.pirlruc.medsilo.domain.record.file

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test

class AttachmentKeysTest {
    private fun hex(text: String): ByteArray = text.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun bytes(range: IntRange): ByteArray = range.map { it.toByte() }.toByteArray()

    @Test
    fun rfc5869CaseOne() {
        val okm = AttachmentKeys.hkdf(ByteArray(22) { 0x0b }, bytes(0..12), bytes(0xf0..0xf9), 42)
        assertArrayEquals(hex("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865"), okm)
    }

    @Test
    fun rfc5869CaseTwoWithLongInputsAndThreeBlocks() {
        val okm = AttachmentKeys.hkdf(bytes(0x00..0x4f), bytes(0x60..0xaf), bytes(0xb0..0xff), 82)
        val expected = "b11e398dc80327a1c8e7f78c596a49344f012eda2d4efad8a050cc4c19afa97c59045a99cac7827271cb41c65e590e09da3275" +
            "600c2f09b8367793a9aca3db71cc30c58179ec3e87c14c01d5c1f3434f1d87"
        assertArrayEquals(hex(expected), okm)
    }

    @Test
    fun rfc5869CaseThreeEmptySaltAndInfo() {
        val okm = AttachmentKeys.hkdf(ByteArray(22) { 0x0b }, ByteArray(0), ByteArray(0), 42)
        assertArrayEquals(hex("8da4e775a563c18f715f802a063c5a31b8a11f5c5ee1879ec3454e5f3c738d2d9d201395faa4b61a96c8"), okm)
    }

    @Test
    fun deriveBindsPersonRecordAndSalt() {
        val salt = ByteArray(32) { it.toByte() }
        val base = AttachmentKeys.derive(Fixtures.key, salt, "default", Fixtures.ID)
        assertEquals(32, base.size)
        assertArrayEquals(base, AttachmentKeys.derive(Fixtures.key, salt, "default", Fixtures.ID))
        listOf(
            AttachmentKeys.derive(Fixtures.key, salt, "anna", Fixtures.ID),
            AttachmentKeys.derive(Fixtures.key, salt, "default", Fixtures.OTHER_ID),
            AttachmentKeys.derive(Fixtures.key, ByteArray(32), "default", Fixtures.ID),
            AttachmentKeys.derive(ByteArray(32), salt, "default", Fixtures.ID),
        ).forEach { assertFalse(base.contentEquals(it)) }
    }
}
