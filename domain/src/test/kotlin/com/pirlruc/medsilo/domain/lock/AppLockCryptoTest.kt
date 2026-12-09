package com.pirlruc.medsilo.domain.lock

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AppLockCryptoTest {
    @Test
    fun pinRulesAcceptFourToEightDigits() {
        assertFalse(AppLockCrypto.pinOk(""))
        assertFalse(AppLockCrypto.pinOk("123"))
        assertFalse(AppLockCrypto.pinOk("123456789"))
        assertFalse(AppLockCrypto.pinOk("12ab"))
        assertTrue(AppLockCrypto.pinOk("1234"))
        assertTrue(AppLockCrypto.pinOk("12345678"))
    }

    @Test
    fun recoveryCodeIsGroupedHexAndNormalizes() {
        val code = AppLockCrypto.generateRecoveryCode()
        assertTrue(code.matches(Regex("[0-9A-F]{4}(-[0-9A-F]{4})+")))
        assertNotEquals(code, AppLockCrypto.generateRecoveryCode())
        assertEquals("ABCDEF", AppLockCrypto.normalizeRecovery("ab cd-ef"))
        assertEquals("0aff", AppLockCrypto.toHex(byteArrayOf(0x0a, 0xff.toByte())))
    }

    @Test
    fun derivedKeyDependsOnSecretSaltAndIterations() {
        val salt = ByteArray(16) { 7 }
        val base = AppLockCrypto.deriveKey("2468", salt, 1_000)
        assertEquals(32, base.size)
        assertTrue(base.contentEquals(AppLockCrypto.deriveKey("2468", salt, 1_000)))
        assertFalse(base.contentEquals(AppLockCrypto.deriveKey("0000", salt, 1_000)))
        assertFalse(base.contentEquals(AppLockCrypto.deriveKey("2468", ByteArray(16), 1_000)))
        assertFalse(base.contentEquals(AppLockCrypto.deriveKey("2468", salt, 1_001)))
        assertTrue(AppLockCrypto.ITERATIONS >= 210_000)
    }
}
