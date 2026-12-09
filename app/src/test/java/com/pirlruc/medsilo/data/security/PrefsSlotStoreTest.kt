package com.pirlruc.medsilo.data.security

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.pirlruc.medsilo.domain.lock.AesGcmAead
import com.pirlruc.medsilo.domain.lock.Keyring
import com.pirlruc.medsilo.domain.lock.LockoutSample
import com.pirlruc.medsilo.domain.lock.Unlock
import javax.crypto.KeyGenerator
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class PrefsSlotStoreTest {
    private val context: Application = ApplicationProvider.getApplicationContext()
    private val aead = AesGcmAead(KeyGenerator.getInstance("AES").apply { init(256) }.generateKey())
    private val name = "slots_${System.nanoTime()}"

    private fun prefs() = SecurePreferences.open(context, name, aead)

    @Test
    fun commitWritesAndRemovesSlotsTogether() {
        val store = PrefsSlotStore(prefs())
        assertNull(store.read("a"))
        assertFalse(store.present("a"))
        assertTrue(store.commit(mapOf("a" to byteArrayOf(1, 2), "b" to byteArrayOf(3))))
        assertArrayEquals(byteArrayOf(1, 2), store.read("a"))
        assertTrue(store.present("b"))
        assertTrue(store.commit(mapOf("a" to null, "b" to byteArrayOf(4))))
        assertFalse(store.present("a"))
        assertArrayEquals(byteArrayOf(4), PrefsSlotStore(prefs()).read("b"))
    }

    @Test
    fun slotsAreSealedAtRestAndAnUnreadableSlotStaysPresent() {
        PrefsSlotStore(prefs()).commit(mapOf("lock.pin" to byteArrayOf(7, 7, 7)))
        val raw = context.getSharedPreferences(name, android.content.Context.MODE_PRIVATE)
        assertTrue(raw.contains("lock.pin"))
        val other = AesGcmAead(KeyGenerator.getInstance("AES").apply { init(256) }.generateKey())
        val wrongKey = PrefsSlotStore(SecurePreferences.open(context, name, other))
        assertTrue(wrongKey.present("lock.pin"))
        assertNull(wrongKey.read("lock.pin"))
    }

    @Test
    fun keyringWorksOverTheSealedStoreAcrossReopen() {
        val clock = { LockoutSample(1L, 1L, 1) }
        val first = Keyring(PrefsSlotStore(prefs()), clock)
        assertTrue(first.provision("2468", "ABCD-1234-EFGH-5678"))
        val key = checkNotNull(first.personKey("default"))
        val reopened = Keyring(PrefsSlotStore(prefs()), clock)
        assertTrue(reopened.isProvisioned())
        assertEquals(Unlock.Wrong, reopened.unlockWithPin("0000"))
        assertEquals(Unlock.Ok, reopened.unlockWithPin("2468"))
        assertArrayEquals(key, reopened.personKey("default"))
    }
}
