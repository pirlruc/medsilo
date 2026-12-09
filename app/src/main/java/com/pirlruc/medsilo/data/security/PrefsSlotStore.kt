package com.pirlruc.medsilo.data.security

import android.content.SharedPreferences
import android.util.Base64
import com.pirlruc.medsilo.domain.lock.SlotStore

/**
 * [SlotStore] over the Keystore-sealed credentials preferences. Slot bytes are Base64 strings,
 * and every [commit] is one atomic preferences write.
 */
internal class PrefsSlotStore(private val prefs: SharedPreferences) : SlotStore {
    override fun read(slot: String): ByteArray? {
        val text = runCatching { prefs.getString(slot, null) }.getOrNull() ?: return null
        return runCatching { Base64.decode(text, Base64.NO_WRAP) }.getOrNull()
    }

    override fun present(slot: String): Boolean = prefs.contains(slot)

    override fun commit(changes: Map<String, ByteArray?>): Boolean {
        val editor = prefs.edit()
        for ((slot, value) in changes) {
            if (value == null) editor.remove(slot) else editor.putString(slot, Base64.encodeToString(value, Base64.NO_WRAP))
        }
        return editor.commitObserved()
    }
}
