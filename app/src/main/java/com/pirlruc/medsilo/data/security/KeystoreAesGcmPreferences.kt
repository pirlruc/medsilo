package com.pirlruc.medsilo.data.security

import android.content.SharedPreferences
import android.util.Base64
import com.pirlruc.medsilo.domain.lock.Aead
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap

/** Key names exactly as stored, readable or not. [SharedPreferences.getAll] hides a value that cannot be decrypted. */
internal interface RawKeys {
    fun rawKeys(): Set<String>
}

/** An editor whose commit is not done until [sync] says the file and its directory are on storage, undone byte for byte otherwise. */
internal interface DurableEditor {
    fun commitDurably(sync: () -> Boolean): Boolean
}

/**
 * [SharedPreferences] that stores values as Keystore AES-256-GCM blobs; key names stay plaintext.
 *
 * A [SharedPreferences.Editor.commit] that returns false has already changed the in-memory map of the platform
 * implementation. The editor here puts the earlier values of every key it touched back in memory, so memory never claims
 * more than the disk holds.
 */
internal class KeystoreAesGcmPreferences(private val delegate: SharedPreferences, private val aead: Aead) :
    SharedPreferences,
    RawKeys {
    private val listeners =
        ConcurrentHashMap<SharedPreferences.OnSharedPreferenceChangeListener, SharedPreferences.OnSharedPreferenceChangeListener>()

    override fun getAll(): MutableMap<String, *> {
        val out = LinkedHashMap<String, Any?>()
        for (key in delegate.all.keys) {
            readValue(key)?.let { out[key] = it }
        }
        return out
    }

    override fun rawKeys(): Set<String> = delegate.all.keys.toSet()

    override fun getString(key: String?, defValue: String?): String? = typed(key, defValue, PrefsPayload::asString)

    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
        typed(key, defValues, PrefsPayload::asStringSet)

    override fun getInt(key: String?, defValue: Int): Int = typed(key, defValue, PrefsPayload::asInt)

    override fun getLong(key: String?, defValue: Long): Long = typed(key, defValue, PrefsPayload::asLong)

    override fun getFloat(key: String?, defValue: Float): Float = typed(key, defValue, PrefsPayload::asFloat)

    override fun getBoolean(key: String?, defValue: Boolean): Boolean = typed(key, defValue, PrefsPayload::asBoolean)

    override fun contains(key: String?): Boolean {
        if (key.isNullOrEmpty()) return false
        // Presence only, so an unreadable slot is not mistaken for a missing one (no silent re-provision).
        return delegate.contains(key)
    }

    override fun edit(): SharedPreferences.Editor = Editor()

    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {
        if (listener == null) return
        val bridge =
            SharedPreferences.OnSharedPreferenceChangeListener { _, changed ->
                listener.onSharedPreferenceChanged(this, changed)
            }
        if (listeners.putIfAbsent(listener, bridge) != null) return
        delegate.registerOnSharedPreferenceChangeListener(bridge)
    }

    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {
        if (listener == null) return
        listeners.remove(listener)?.let { delegate.unregisterOnSharedPreferenceChangeListener(it) }
    }

    private fun <T> typed(key: String?, defValue: T, decode: (ByteArray) -> T?): T {
        val plain = plainOrNull(key) ?: return defValue
        return decode(plain) ?: throw ClassCastException(key)
    }

    private fun readValue(key: String): Any? {
        val plain = plainOrNull(key) ?: return null
        return PrefsPayload.decode(plain)
    }

    private fun plainOrNull(key: String?): ByteArray? {
        val stored = if (key.isNullOrEmpty()) null else runCatching { delegate.getString(key, null) }.getOrNull()
        val blob = stored?.let { runCatching { Base64.decode(it, Base64.NO_WRAP) }.getOrNull() }
        val associated = key?.toByteArray(StandardCharsets.UTF_8)
        if (blob == null || associated == null) return null
        return aead.open(associated, blob)
    }

    private inner class Editor :
        SharedPreferences.Editor,
        DurableEditor {
        private val inner = delegate.edit()
        private val touched = LinkedHashSet<String>()
        private var cleared = false

        override fun putString(key: String?, value: String?): SharedPreferences.Editor {
            if (value == null) return remove(key)
            return putEncoded(key, PrefsPayload.encodeString(value))
        }

        override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor {
            if (values == null) return remove(key)
            return putEncoded(key, PrefsPayload.encodeStringSet(values))
        }

        override fun putInt(key: String?, value: Int): SharedPreferences.Editor = putEncoded(key, PrefsPayload.encodeInt(value))

        override fun putLong(key: String?, value: Long): SharedPreferences.Editor = putEncoded(key, PrefsPayload.encodeLong(value))

        override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = putEncoded(key, PrefsPayload.encodeFloat(value))

        override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = putEncoded(key, PrefsPayload.encodeBoolean(value))

        override fun remove(key: String?): SharedPreferences.Editor {
            if (key.isNullOrEmpty()) return this
            touched += key
            inner.remove(key)
            return this
        }

        override fun clear(): SharedPreferences.Editor {
            cleared = true
            inner.clear()
            return this
        }

        override fun commit(): Boolean {
            val before = delegate.all.filterValues { it is String }
            if (inner.commitObserved()) return true
            undoEditor(before).apply()
            return false
        }

        /**
         * Commit, then [sync]. A failed commit puts the earlier raw values back in memory. A failed sync writes them back to
         * storage too (best effort) and answers false, so storage holds the old or the new values and memory the old ones.
         */
        override fun commitDurably(sync: () -> Boolean): Boolean {
            val before = delegate.all.filterValues { it is String }
            if (!inner.commitObserved()) {
                undoEditor(before).apply()
                return false
            }
            if (sync()) return true
            rollBack(before, sync)
            return false
        }

        private fun rollBack(before: Map<String, Any?>, sync: () -> Boolean): Boolean = undoEditor(before).commitObserved() && sync()

        /** An editor that puts [before] back for every key this editor changed. */
        private fun undoEditor(before: Map<String, Any?>): SharedPreferences.Editor {
            val undo = delegate.edit()
            val keys = if (cleared) before.keys + delegate.all.keys else touched
            if (cleared) undo.clear()
            for (key in keys) {
                val raw = before[key] as? String
                if (raw == null) undo.remove(key) else undo.putString(key, raw)
            }
            return undo
        }

        override fun apply() {
            inner.apply()
        }

        private fun putEncoded(key: String?, plain: ByteArray): SharedPreferences.Editor {
            if (key.isNullOrEmpty()) return this
            touched += key
            val sealed = aead.seal(key.toByteArray(StandardCharsets.UTF_8), plain)
            inner.putString(key, Base64.encodeToString(sealed, Base64.NO_WRAP))
            return this
        }
    }
}
