package com.pirlruc.medsilo.data.security

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import com.pirlruc.medsilo.domain.lock.Aead
import com.pirlruc.medsilo.domain.lock.AesGcmAead
import java.io.File
import javax.crypto.KeyGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class SecurePreferencesTest {
    @Test
    fun roundTripsStringBooleanIntAndLong() {
        val prefs = SecurePreferences.open(context(), uniqueName(), softwareAead())
        assertTrue(
            prefs.edit()
                .putString("wrap", "deadbeef")
                .putBoolean("biometric", true)
                .putInt("attempts", 4)
                .putLong("until", 99L)
                .commit(),
        )
        assertEquals("deadbeef", prefs.getString("wrap", null))
        assertTrue(prefs.getBoolean("biometric", false))
        assertEquals(4, prefs.getInt("attempts", 0))
        assertEquals(99L, prefs.getLong("until", 0L))
        assertTrue(prefs.contains("wrap"))
    }

    @Test
    fun roundTripsFloatAndStringSet() {
        val prefs = SecurePreferences.open(context(), uniqueName(), softwareAead())
        val symbols = mutableSetOf("VWCE", "AAPL")
        assertTrue(prefs.edit().putFloat("weight", 1.5f).putStringSet("symbols", symbols).commit())
        assertEquals(1.5f, prefs.getFloat("weight", 0f), 0f)
        assertEquals(symbols, prefs.getStringSet("symbols", null))
    }

    @Test
    fun xmlDoesNotContainPlaintextValues() {
        val name = uniqueName()
        val prefs = SecurePreferences.open(context(), name, softwareAead())
        prefs.edit().putString("sqlcipher_wrap_pin", "wrap-hex-secret").commit()
        val xml = File(context().applicationInfo.dataDir, "shared_prefs/$name.xml")
        assertFalse(xml.readText().contains("wrap-hex-secret"))
        assertNotEquals("wrap-hex-secret", rawDelegate(name).getString("sqlcipher_wrap_pin", null))
    }

    @Test
    fun clearWipesUserKeys() {
        val name = uniqueName()
        val aead = softwareAead()
        val prefs = SecurePreferences.open(context(), name, aead)
        prefs.edit().putString("wrap", "secret").commit()
        prefs.edit().clear().commit()
        assertNull(prefs.getString("wrap", null))
        assertFalse(prefs.contains("wrap"))
        assertNull(SecurePreferences.open(context(), name, aead).getString("wrap", null))
    }

    @Test
    fun missingKeysReturnDefaults() {
        val prefs = SecurePreferences.open(context(), uniqueName(), softwareAead())
        assertNull(prefs.getString("missing", null))
        assertEquals("fallback", prefs.getString("missing", "fallback"))
        assertFalse(prefs.getBoolean("missing", false))
        assertEquals(7, prefs.getInt("missing", 7))
        assertEquals(8L, prefs.getLong("missing", 8L))
    }

    @Test
    fun tamperedBlobFailsClosed() {
        val name = uniqueName()
        val prefs = SecurePreferences.open(context(), name, softwareAead())
        prefs.edit().putString("wrap", "secret").commit()
        rawDelegate(name).edit().putString("wrap", "AAAA").commit()
        assertTrue(prefs.contains("wrap"))
        assertNull(prefs.getString("wrap", null))
        assertEquals("fallback", prefs.getString("wrap", "fallback"))
    }

    @Test
    fun nonStringStoredValueFailsClosed() {
        val name = uniqueName()
        val prefs = SecurePreferences.open(context(), name, softwareAead())
        rawDelegate(name).edit().putInt("wrap", 1).commit()
        assertTrue(prefs.contains("wrap"))
        assertNull(prefs.getString("wrap", null))
    }

    @Test
    fun getAllDecryptsReadableValuesAndSkipsUnreadableOnes() {
        val name = uniqueName()
        val prefs = SecurePreferences.open(context(), name, softwareAead())
        prefs.edit().putString("a", "1").putInt("b", 2).putString("bad", "x").commit()
        rawDelegate(name).edit().putString("bad", "AAAA").putString("notbase64", "***").commit()
        assertEquals(mapOf("a" to "1", "b" to 2), prefs.all)
        assertNull(prefs.getString("notbase64", null))
    }

    @Test
    fun wrongTypeReadThrowsClassCast() {
        val prefs = SecurePreferences.open(context(), uniqueName(), softwareAead())
        prefs.edit().putString("a", "1").commit()
        assertTrue(runCatching { prefs.getInt("a", 0) }.exceptionOrNull() is ClassCastException)
    }

    @Test
    fun nullAndEmptyKeysAndValuesAreIgnoredOrRemove() {
        val prefs = SecurePreferences.open(context(), uniqueName(), softwareAead())
        assertFalse(prefs.contains(null))
        assertFalse(prefs.contains(""))
        assertEquals("d", prefs.getString(null, "d"))
        prefs.edit().putString("a", "1").putStringSet("s", setOf("x")).commit()
        prefs.edit().putString(null, "x").putString("", "x").remove(null).remove("").putString("a", null).putStringSet("s", null).commit()
        assertFalse(prefs.contains("a"))
        assertFalse(prefs.contains("s"))
        prefs.registerOnSharedPreferenceChangeListener(null)
        prefs.unregisterOnSharedPreferenceChangeListener(null)
        prefs.unregisterOnSharedPreferenceChangeListener { _, _ -> }
    }

    @Test
    fun applyAndRemoveTakeEffect() {
        val prefs = SecurePreferences.open(context(), uniqueName(), softwareAead())
        prefs.edit().putLong("l", 5L).putFloat("f", 1.5f).apply()
        assertEquals(5L, prefs.getLong("l", 0L))
        assertEquals(1.5f, prefs.getFloat("f", 0f), 0f)
        prefs.edit().remove("l").commit()
        assertFalse(prefs.contains("l"))
    }

    @Test
    fun duplicateListenerRegistrationIsIdempotent() {
        val prefs = SecurePreferences.open(context(), uniqueName(), softwareAead())
        var count = 0
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> count += 1 }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        prefs.registerOnSharedPreferenceChangeListener(listener)
        prefs.edit().putString("wrap", "secret").commit()
        assertEquals(1, count)
        prefs.unregisterOnSharedPreferenceChangeListener(listener)
        prefs.edit().putString("wrap", "again").commit()
        assertEquals(1, count)
    }

    private fun context(): Application = ApplicationProvider.getApplicationContext()

    private fun uniqueName(): String = "sp_${System.nanoTime()}"

    private fun softwareAead(): Aead {
        val generator = KeyGenerator.getInstance("AES")
        generator.init(256)
        return AesGcmAead(generator.generateKey())
    }

    private fun rawDelegate(logicalName: String): SharedPreferences = context().getSharedPreferences(logicalName, Context.MODE_PRIVATE)
}
