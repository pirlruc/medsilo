package com.pirlruc.medsilo.data.security

import android.content.SharedPreferences
import android.util.Base64
import com.pirlruc.medsilo.domain.lock.SlotStore

/**
 * [SlotStore] over the Keystore-sealed credentials preferences. Slot bytes are Base64 strings,
 * and every [commit] is one atomic preferences write that is also on storage (file, then directory, through [syncStorage])
 * before it answers true. A failed sync puts the previous raw values back, so a false answer means "as before".
 */
internal class PrefsSlotStore(private val prefs: SharedPreferences, private val syncStorage: () -> Boolean) : SlotStore {
    override fun read(slot: String): ByteArray? {
        val text = runCatching { prefs.getString(slot, null) }.getOrNull() ?: return null
        return runCatching { Base64.decode(text, Base64.NO_WRAP) }.getOrNull()
    }

    override fun present(slot: String): Boolean = prefs.contains(slot)

    @Synchronized
    override fun commit(changes: Map<String, ByteArray?>): Boolean {
        // Fails closed: only a durable editor can put the old values back, so a plain preferences file is never written.
        val editor = prefs.edit()
        check(editor is DurableEditor) { "Slots need preferences with a durable, rolling-back editor." }
        for ((slot, value) in changes) {
            if (value == null) editor.remove(slot) else editor.putString(slot, Base64.encodeToString(value, Base64.NO_WRAP))
        }
        return editor.commitDurably(syncStorage)
    }

    override fun names(): Set<String> = (prefs as? RawKeys)?.rawKeys() ?: prefs.all.keys.toSet()
}
