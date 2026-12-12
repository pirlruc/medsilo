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
        val store = PrefsSlotStore(prefs()) { true }
        assertNull(store.read("a"))
        assertFalse(store.present("a"))
        assertTrue(store.commit(mapOf("a" to byteArrayOf(1, 2), "b" to byteArrayOf(3))))
        assertArrayEquals(byteArrayOf(1, 2), store.read("a"))
        assertTrue(store.present("b"))
        assertTrue(store.commit(mapOf("a" to null, "b" to byteArrayOf(4))))
        assertFalse(store.present("a"))
        assertArrayEquals(byteArrayOf(4), PrefsSlotStore(prefs()) { true }.read("b"))
    }

    @Test
    fun slotsAreSealedAtRestAndAnUnreadableSlotStaysPresent() {
        PrefsSlotStore(prefs()) { true }.commit(mapOf("lock.pin" to byteArrayOf(7, 7, 7)))
        val raw = context.getSharedPreferences(name, android.content.Context.MODE_PRIVATE)
        assertTrue(raw.contains("lock.pin"))
        val other = AesGcmAead(KeyGenerator.getInstance("AES").apply { init(256) }.generateKey())
        val wrongKey = PrefsSlotStore(SecurePreferences.open(context, name, other)) { true }
        assertTrue(wrongKey.present("lock.pin"))
        assertNull(wrongKey.read("lock.pin"))
    }

    @Test
    fun keyringWorksOverTheSealedStoreAcrossReopen() {
        val clock = { LockoutSample(1L, 1L, 1) }
        val first = Keyring(PrefsSlotStore(prefs()) { true }, clock)
        assertTrue(first.provision("2468", "ABCD-1234-EFGH-5678"))
        val key = checkNotNull(first.personKey("default"))
        val reopened = Keyring(PrefsSlotStore(prefs()) { true }, clock)
        assertTrue(reopened.isProvisioned())
        assertEquals(Unlock.Wrong, reopened.unlockWithPin("0000"))
        assertEquals(Unlock.Ok, reopened.unlockWithPin("2468"))
        assertArrayEquals(key, reopened.personKey("default"))
    }

    @Test
    fun namesListEveryStoredKeyIncludingOnesThatCannotBeRead() {
        val store = PrefsSlotStore(prefs()) { true }
        store.commit(mapOf("lock.pin" to byteArrayOf(1), "vault.default" to byteArrayOf(2)))
        val other = AesGcmAead(KeyGenerator.getInstance("AES").apply { init(256) }.generateKey())
        val wrongKey = PrefsSlotStore(SecurePreferences.open(context, name, other)) { true }
        assertNull(wrongKey.read("lock.pin"))
        assertEquals(setOf("lock.pin", "vault.default"), wrongKey.names())
        val plain = context.getSharedPreferences("plain_$name", android.content.Context.MODE_PRIVATE)
        plain.edit().putString("a", "x").commit()
        assertEquals(setOf("a"), PrefsSlotStore(plain) { true }.names())
    }

    @Test
    fun syncAsksTheStorageAndReportsItsAnswer() {
        var answer = true
        val store = PrefsSlotStore(prefs()) { answer }
        assertTrue(store.sync())
        answer = false
        assertFalse(store.sync())
    }

    @Test
    fun aCommitThatReturnsFalseLeavesMemoryAsItWas() {
        val failing = Failing()
        val store = PrefsSlotStore(failing.sealed()) { true }
        assertTrue(store.commit(mapOf("keep" to byteArrayOf(1), "drop" to byteArrayOf(2))))
        failing.on = true
        assertFalse(store.commit(mapOf("keep" to byteArrayOf(9), "drop" to null, "new" to byteArrayOf(3))))
        assertArrayEquals(byteArrayOf(1), store.read("keep"))
        assertArrayEquals(byteArrayOf(2), store.read("drop"))
        assertFalse(store.present("new"))
        assertEquals(setOf("keep", "drop"), store.names())
        failing.on = false
        assertTrue(store.commit(mapOf("new" to byteArrayOf(3))))
        assertTrue(store.present("new"))
    }

    @Test
    fun aFailedClearPutsEverythingBack() {
        val failing = Failing()
        val flaky = failing.sealed()
        flaky.edit().putString("a", "1").putString("b", "2").commit()
        failing.on = true
        assertFalse(flaky.edit().clear().putString("c", "3").commit())
        assertEquals("1", flaky.getString("a", null))
        assertEquals("2", flaky.getString("b", null))
        assertNull(flaky.getString("c", null))
    }

    /** Preferences whose platform commit changes memory and then reports a failed disk write, as the platform does. */
    private inner class Failing {
        var on = false

        fun sealed(): android.content.SharedPreferences {
            val raw = context.getSharedPreferences("fail_$name", android.content.Context.MODE_PRIVATE)
            val flaky = object : android.content.SharedPreferences by raw {
                override fun edit(): android.content.SharedPreferences.Editor {
                    val inner = raw.edit()
                    return object : android.content.SharedPreferences.Editor by inner {
                        override fun commit(): Boolean = inner.commit() && !on
                    }
                }
            }
            return KeystoreAesGcmPreferences(flaky, aead)
        }
    }
}
