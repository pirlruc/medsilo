package com.pirlruc.medsilo.domain.lock

import javax.crypto.KeyGenerator
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class AeadTest {
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val aead: Aead = AesGcmAead(key)
    private val aad = "slot".toByteArray()

    @Test
    fun roundTripsAndRandomizesTheIv() {
        val plain = "secret".toByteArray()
        val a = aead.seal(aad, plain)
        assertArrayEquals(plain, aead.open(aad, a))
        assertFalse(a.contentEquals(aead.seal(aad, plain)))
    }

    @Test
    fun wrongAadWrongKeyAndTamperedBlobsOpenToNull() {
        val blob = aead.seal(aad, "secret".toByteArray())
        assertNull(aead.open("other".toByteArray(), blob))
        val otherKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        assertNull(AesGcmAead(otherKey).open(aad, blob))
        val flipped = blob.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
        assertNull(aead.open(aad, flipped))
    }

    @Test
    fun malformedFramingOpensToNull() {
        assertNull(aead.open(aad, ByteArray(0)))
        assertNull(aead.open(aad, byteArrayOf(12, 1, 2, 3)))
        assertNull(aead.open(aad, byteArrayOf(2) + ByteArray(40)))
        assertNull(aead.open(aad, byteArrayOf(40) + ByteArray(80)))
        assertNull(aead.open(aad, byteArrayOf(12) + ByteArray(12 + 16)))
    }
}
