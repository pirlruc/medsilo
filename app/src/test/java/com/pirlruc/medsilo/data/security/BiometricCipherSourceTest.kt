package com.pirlruc.medsilo.data.security

import android.app.Application
import android.security.keystore.KeyPermanentlyInvalidatedException
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class BiometricCipherSourceTest {
    @Before
    fun install() = FakeAndroidKeyStore.install()

    @After
    fun uninstall() = FakeAndroidKeyStore.uninstall()

    @Test
    fun encryptAndDecryptShareOneBuildTypeKey() {
        val source = KeystoreBiometricCipherSource(debug = true)
        val encrypt = source.encrypt()
        assertNotNull(FakeAndroidKeyStore.keys["com.pirlruc.medsilo.bio_master.debug"])
        assertNull(FakeAndroidKeyStore.keys["com.pirlruc.medsilo.bio_master.release"])
        val sealed = encrypt.doFinal(byteArrayOf(1, 2, 3))
        val opened = source.decrypt(encrypt.iv).doFinal(sealed)
        assertArrayEquals(byteArrayOf(1, 2, 3), opened)
    }

    @Test
    fun releaseBuildsUseTheReleaseAlias() {
        KeystoreBiometricCipherSource(debug = false).encrypt()
        assertNotNull(FakeAndroidKeyStore.keys["com.pirlruc.medsilo.bio_master.release"])
    }

    @Test
    fun missingKeyReadsAsInvalidatedAndDeleteRemovesIt() {
        val source = KeystoreBiometricCipherSource(debug = true)
        val error = runCatching { source.decrypt(ByteArray(12)) }.exceptionOrNull()
        assertTrue(error is KeyPermanentlyInvalidatedException)
        source.encrypt()
        source.delete()
        assertNull(FakeAndroidKeyStore.keys["com.pirlruc.medsilo.bio_master.debug"])
    }
}
