package com.pirlruc.medsilo.data.security

import android.app.Application
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class KeystoreAesGcmKeyTest {
    @Before
    fun install() = FakeAndroidKeyStore.install()

    @After
    fun uninstall() = FakeAndroidKeyStore.uninstall()

    @Test
    fun createsOnceAndFindsTheSameKey() {
        assertNull(KeystoreAesGcmKey.find("a"))
        val first = KeystoreAesGcmKey.getOrCreate("a", userAuthenticationRequired = false, invalidatedByBiometricEnrollment = false)
        assertSame(first, KeystoreAesGcmKey.find("a"))
        assertSame(first, KeystoreAesGcmKey.getOrCreate("a"))
        assertEquals(1, FakeAndroidKeyStore.keys.size)
    }

    @Test
    fun biometricKeysRequirePerUseAuthAndEnrollmentInvalidation() {
        KeystoreAesGcmKey.getOrCreate("bio")
        val spec = checkNotNull(FakeAndroidKeyStore.specs["bio"])
        assertTrue(spec.isUserAuthenticationRequired)
        assertTrue(spec.isInvalidatedByBiometricEnrollment)
        assertEquals(0, spec.userAuthenticationValidityDurationSeconds)
        assertEquals(256, spec.keySize)
    }

    @Test
    fun preferenceKeysNeedNoUserAuthentication() {
        KeystoreAesGcmKey.getOrCreate("prefs", userAuthenticationRequired = false, invalidatedByBiometricEnrollment = false)
        val spec = checkNotNull(FakeAndroidKeyStore.specs["prefs"])
        assertFalse(spec.isUserAuthenticationRequired)
    }

    @Test
    fun deleteRemovesTheKeyAndIgnoresMissingAliases() {
        KeystoreAesGcmKey.getOrCreate("gone", userAuthenticationRequired = false)
        KeystoreAesGcmKey.delete("gone")
        KeystoreAesGcmKey.delete("never-existed")
        assertNull(KeystoreAesGcmKey.find("gone"))
    }

    @Test
    fun androidKeystoreAeadSealsAndOpensWithABuildTypeAlias() {
        val aead = AndroidKeystoreAesGcmAead(debug = true)
        val sealed = aead.seal(byteArrayOf(1), byteArrayOf(9, 9))
        assertTrue(byteArrayOf(9, 9).contentEquals(aead.open(byteArrayOf(1), sealed)))
        assertNotNull(KeystoreAesGcmKey.find(PrefsKeyAlias.DEBUG))
        assertNull(KeystoreAesGcmKey.find(PrefsKeyAlias.RELEASE))
        AndroidKeystoreAesGcmAead(debug = false)
        assertNotNull(KeystoreAesGcmKey.find(PrefsKeyAlias.RELEASE))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class KeystoreAesGcmKeyLegacyApiTest {
    @Before
    fun install() = FakeAndroidKeyStore.install()

    @After
    fun uninstall() = FakeAndroidKeyStore.uninstall()

    @Test
    fun apiBelowThirtyUsesTheValidityDurationCall() {
        KeystoreAesGcmKey.getOrCreate("legacy")
        val spec = checkNotNull(FakeAndroidKeyStore.specs["legacy"])
        assertTrue(spec.isUserAuthenticationRequired)
        assertEquals(-1, spec.userAuthenticationValidityDurationSeconds)
    }
}
