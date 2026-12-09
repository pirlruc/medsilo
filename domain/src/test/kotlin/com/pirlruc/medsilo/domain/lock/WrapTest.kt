package com.pirlruc.medsilo.domain.lock

import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.Random
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WrapTest {
    private val master = ByteArray(32) { it.toByte() }

    @Test
    fun secretWrapRoundTripsPerPurpose() {
        val blob = SecretWrap.seal("2468", Purpose.PIN, master, SecureRandom(byteArrayOf(1, 2)))
        assertTrue(SecretWrap.supports(blob))
        assertArrayEquals(master, SecretWrap.open("2468", Purpose.PIN, blob))
        assertFalse(blob.contentEquals(SecretWrap.seal("2468", Purpose.PIN, master)))
    }

    @Test
    fun secretWrapRejectsWrongSecretSwappedPurposeAndTamper() {
        val blob = SecretWrap.seal("2468", Purpose.PIN, master)
        assertNull(SecretWrap.open("0000", Purpose.PIN, blob))
        assertNull(SecretWrap.open("2468", Purpose.RECOVERY, blob))
        val flipped = blob.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
        assertNull(SecretWrap.open("2468", Purpose.PIN, flipped))
        val header = blob.copyOf().also { it[10] = (it[10].toInt() xor 1).toByte() }
        assertNull(SecretWrap.open("2468", Purpose.PIN, header))
    }

    @Test
    fun secretWrapFailsClosedOnUnsupportedFormats() {
        val blob = SecretWrap.seal("2468", Purpose.PIN, master)
        assertNull(SecretWrap.open("2468", Purpose.PIN, blob.copyOf(10)))
        assertNull(SecretWrap.open("2468", Purpose.PIN, ByteArray(0)))
        assertFalse(SecretWrap.supports(blob.copyOf().also { it[0] = 2 }))
        assertFalse(SecretWrap.supports(blob.copyOf().also { it[1] = 2 }))
        assertFalse(SecretWrap.supports(withIterations(blob, SecretWrap.MIN_ITERATIONS - 1)))
        assertFalse(SecretWrap.supports(withIterations(blob, SecretWrap.MAX_ITERATIONS + 1)))
        assertFalse(SecretWrap.supports(withIterations(blob, -1)))
        assertTrue(SecretWrap.supports(withIterations(blob, SecretWrap.MAX_ITERATIONS)))
        assertNull(SecretWrap.open("2468", Purpose.PIN, withIterations(blob, SecretWrap.MAX_ITERATIONS + 1)))
    }

    @Test
    fun secretWrapRequiresAThirtyTwoByteKey() {
        assertThrows(IllegalArgumentException::class.java) { SecretWrap.seal("2468", Purpose.PIN, ByteArray(16)) }
    }

    @Test
    fun vaultWrapRoundTripsAndBindsMasterAndId() {
        val key = ByteArray(32) { 9 }
        val blob = VaultKeyWrap.seal(master, "anna", key)
        assertArrayEquals(key, VaultKeyWrap.open(master, "anna", blob))
        assertNull(VaultKeyWrap.open(master, "bob", blob))
        assertNull(VaultKeyWrap.open(ByteArray(32), "anna", blob))
        assertNull(VaultKeyWrap.open(master, "anna", blob.copyOf().also { it[0] = 2 }))
        assertNull(VaultKeyWrap.open(master, "anna", blob.copyOf(20)))
        assertNull(VaultKeyWrap.open(master, "anna", ByteArray(0)))
        assertFalse(blob.contentEquals(VaultKeyWrap.seal(master, "anna", key)))
    }

    @Test
    fun parsersNeverThrowOnRandomBytes() {
        val random = Random(77)
        repeat(300) {
            val bytes = ByteArray(random.nextInt(120)).also(random::nextBytes)
            if (bytes.isNotEmpty() && it % 2 == 0) bytes[0] = 1
            if (bytes.size > 1 && it % 4 == 0) bytes[1] = 1
            SecretWrap.supports(bytes)
            assertNull(SecretWrap.open("1234", Purpose.PIN, bytes.copyOf(minOf(bytes.size, 5))))
            assertNull(VaultKeyWrap.open(master, "x", bytes))
        }
        assertEquals(0, SecretWrap.open("1234", Purpose.RECOVERY, ByteArray(0))?.size ?: 0)
    }

    private fun withIterations(blob: ByteArray, iterations: Int): ByteArray {
        val copy = blob.copyOf()
        ByteBuffer.wrap(copy, 2, 4).putInt(iterations)
        return copy
    }
}
