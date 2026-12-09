package com.pirlruc.medsilo.ui.lock

import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.UserNotAuthenticatedException
import com.pirlruc.medsilo.data.security.BiometricCipherSource
import java.security.GeneralSecurityException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A software stand-in for the Keystore-backed source; [failure] makes the next cipher request throw. */
internal class SoftwareCipherSource : BiometricCipherSource {
    private val key: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    var failure: GeneralSecurityException? = null
    var deletes = 0

    override fun encrypt(): Cipher = fail().let { Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, key) } }

    override fun decrypt(iv: ByteArray): Cipher = fail().let {
        Cipher.getInstance(TRANSFORM).apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv)) }
    }

    override fun delete() {
        deletes += 1
    }

    private fun fail() {
        failure?.let { throw it }
    }

    private companion object {
        const val TRANSFORM = "AES/GCM/NoPadding"
        const val TAG_BITS = 128
    }
}

class BiometricMasterWrapTest {
    private val source = SoftwareCipherSource()
    private val wrap = BiometricMasterWrap(source)
    private val master = ByteArray(32) { it.toByte() }

    private fun sealed(): ByteArray {
        val ready = wrap.prepareSeal() as Prepared.Ready
        return checkNotNull(wrap.seal(ready.cipher, master))
    }

    @Test
    fun sealThenOpenRoundTrips() {
        val blob = sealed()
        assertEquals(1, blob[0].toInt())
        val ready = wrap.prepareOpen(blob) as Prepared.Ready
        assertArrayEquals(master, wrap.open(ready.cipher, blob))
    }

    @Test
    fun shortOrUnknownVersionBlobsNeedThePin() {
        assertEquals(Prepared.NeedsPin, wrap.prepareOpen(ByteArray(10)))
        val blob = sealed().also { it[0] = 2 }
        assertEquals(Prepared.NeedsPin, wrap.prepareOpen(blob))
    }

    @Test
    fun tamperedBlobOpensToNull() {
        val blob = sealed()
        val ready = wrap.prepareOpen(blob) as Prepared.Ready
        blob[blob.size - 1] = (blob[blob.size - 1] + 1).toByte()
        assertNull(wrap.open(ready.cipher, blob))
    }

    @Test
    fun sealWithAnUnusableCipherIsNull() {
        val ready = wrap.prepareSeal() as Prepared.Ready
        ready.cipher.doFinal(ByteArray(1))
        assertNull(wrap.seal(ready.cipher, master))
    }

    @Test
    fun invalidationDeletesTheKeyAndReportsIt() {
        source.failure = KeyPermanentlyInvalidatedException("enrolled")
        assertEquals(Prepared.Invalidated, wrap.prepareSeal())
        assertEquals(1, source.deletes)
    }

    @Test
    fun invalidationWrappedInAnotherExceptionIsStillFound() {
        source.failure = GeneralSecurityException("outer", KeyPermanentlyInvalidatedException("inner"))
        assertEquals(Prepared.Invalidated, wrap.prepareSeal())
    }

    @Test
    fun otherFailuresKeepTheKey() {
        source.failure = UserNotAuthenticatedException()
        assertEquals(Prepared.NeedsPin, wrap.prepareSeal())
        assertEquals(0, source.deletes)
        wrap.delete()
        assertEquals(1, source.deletes)
    }
}
