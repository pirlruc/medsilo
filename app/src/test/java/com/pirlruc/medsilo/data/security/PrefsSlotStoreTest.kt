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

    /** A new platform instance over the credentials file, as after a restart: it reads the file, not the cached memory. */
    private fun onDisk(): android.content.SharedPreferences {
        val credentials = java.io.File(context.dataDir, "shared_prefs/$name.xml")
        val impl = Class.forName("android.app.SharedPreferencesImpl")
        val constructor = impl.getDeclaredConstructor(java.io.File::class.java, Int::class.javaPrimitiveType).apply { isAccessible = true }
        return constructor.newInstance(credentials, android.content.Context.MODE_PRIVATE) as android.content.SharedPreferences
    }

    @Test
    fun commitsAreSerializedSoARollbackCannotPutBackValuesAnotherCommitCaptured() {
        val syncs = java.util.concurrent.atomic.AtomicInteger()
        val firstInside = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val secondRan = java.util.concurrent.atomic.AtomicBoolean(false)
        val store = PrefsSlotStore(prefs()) {
            if (syncs.incrementAndGet() == 1) {
                firstInside.countDown()
                release.await()
            } else {
                secondRan.set(true)
            }
            true
        }
        val first = Thread { store.commit(mapOf("a" to byteArrayOf(1))) }
        val second = Thread { store.commit(mapOf("b" to byteArrayOf(2))) }
        first.start()
        firstInside.await()
        second.start()
        // Wait without sleeping until the second thread is parked on the store's monitor, or finished (no lock).
        val deadline = System.nanoTime() + 10_000_000_000L
        while (second.state != Thread.State.BLOCKED && second.state != Thread.State.TERMINATED && System.nanoTime() < deadline) Thread.onSpinWait()
        val blocked = second.state == Thread.State.BLOCKED
        val ranInside = secondRan.get()
        release.countDown()
        first.join()
        second.join()
        assertTrue("the second commit must wait for the first", blocked && !ranInside)
        assertTrue(store.present("a") && store.present("b"))
    }

    @Test
    fun aPlainPreferencesFileIsNeverWrittenBecauseItCannotRollBack() {
        val plain = context.getSharedPreferences("plain2_$name", android.content.Context.MODE_PRIVATE)
        assertTrue(runCatching { PrefsSlotStore(plain) { true }.commit(mapOf("a" to byteArrayOf(1))) }.exceptionOrNull() is IllegalStateException)
        assertFalse(plain.contains("a"))
    }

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
    fun everyCommitSyncsTheFileThenTheDirectoryOnceAfterTheWrite() {
        val events = mutableListOf<String>()
        val store = PrefsSlotStore(prefs()) {
            events += "sync:" + (prefs().getString("a", null) != null)
            true
        }
        assertTrue(store.commit(mapOf("a" to byteArrayOf(1))))
        assertTrue(store.commit(mapOf("a" to null)))
        assertEquals(listOf("sync:true", "sync:false"), events)
    }

    @Test
    fun aFailedSyncAnswersFalseAndPutsTheOldValuesBack() {
        var syncOk = true
        val store = PrefsSlotStore(prefs()) { syncOk }
        assertTrue(store.commit(mapOf("keep" to byteArrayOf(1), "drop" to byteArrayOf(2))))
        syncOk = false
        assertFalse(store.commit(mapOf("keep" to byteArrayOf(9), "drop" to null, "new" to byteArrayOf(3))))
        assertArrayEquals(byteArrayOf(1), store.read("keep"))
        assertArrayEquals(byteArrayOf(2), store.read("drop"))
        assertFalse(store.present("new"))
        assertEquals(setOf("keep", "drop"), store.names())
        // The file on disk holds the old values too, not only memory: a new platform instance reads it.
        assertEquals(setOf("keep", "drop"), onDisk().all.keys)
        syncOk = true
        assertTrue(store.commit(mapOf("new" to byteArrayOf(3))))
    }

    @Test
    fun aFailedSyncKeepsAnUnreadableSlotByteForByte() {
        PrefsSlotStore(prefs()) { true }.commit(mapOf("lock.pin" to byteArrayOf(7, 7, 7), "other" to byteArrayOf(1)))
        val raw = context.getSharedPreferences(name, android.content.Context.MODE_PRIVATE)
        val sealed = raw.getString("lock.pin", null)
        val other = AesGcmAead(KeyGenerator.getInstance("AES").apply { init(256) }.generateKey())
        val wrongKey = PrefsSlotStore(SecurePreferences.open(context, name, other)) { false }
        assertNull(wrongKey.read("lock.pin"))
        assertFalse(wrongKey.commit(mapOf("lock.pin" to byteArrayOf(1), "other" to null)))
        assertEquals(sealed, raw.getString("lock.pin", null))
        assertTrue(wrongKey.present("lock.pin"))
        assertTrue(wrongKey.present("other"))
    }

    @Test
    fun aFailedSyncPutsAClearedFileBack() {
        val sealed = prefs()
        sealed.edit().putString("a", "1").putString("b", "2").commit()
        assertFalse((sealed.edit().clear().putString("c", "3") as DurableEditor).commitDurably { false })
        assertEquals("1", sealed.getString("a", null))
        assertEquals("2", sealed.getString("b", null))
        assertNull(sealed.getString("c", null))
    }

    @Test
    fun theBackupFileWinsAtReopenSoAWholeOlderStateComesBack() {
        val credentials = java.io.File(context.dataDir, "shared_prefs/$name.xml")
        val store = PrefsSlotStore(prefs()) { true }
        assertTrue(store.commit(mapOf("a" to byteArrayOf(1))))
        val stateA = credentials.readBytes()
        assertTrue(store.commit(mapOf("a" to byteArrayOf(2))))
        java.io.File(credentials.path + ".bak").writeBytes(stateA)
        // A new platform instance over the same path, as after a restart, loads the backup and drops the file that replaced it.
        val reopened = onDisk()
        val read = PrefsSlotStore(KeystoreAesGcmPreferences(reopened, aead)) { true }.read("a")
        assertArrayEquals(byteArrayOf(1), read)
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
