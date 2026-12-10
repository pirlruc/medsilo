package com.pirlruc.medsilo.ui.records

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner

/**
 * Activity-scoped holder of one [ViewModelStore] per back-stack entry, so screen state survives
 * rotation but not the session it belongs to. Every store is cleared when the session key changes
 * (unlock after eviction, person switch) and when its entry leaves the back stack.
 */
class RecordsStores : ViewModel() {
    private var session: Any? = null
    private val stores = LinkedHashMap<String, ViewModelStore>()

    /** Store owner for entry [entryKey] of [sessionKey]. */
    fun owner(sessionKey: Any, entryKey: String): ViewModelStoreOwner {
        if (sessionKey !== session) {
            clearAll()
            session = sessionKey
        }
        val store = stores.getOrPut(entryKey) { ViewModelStore() }
        return object : ViewModelStoreOwner {
            override val viewModelStore: ViewModelStore = store
        }
    }

    /** Clear the stores of entries that are no longer on the back stack. */
    fun retain(entryKeys: Collection<String>) {
        val gone = stores.keys.filterNot { it in entryKeys }
        gone.forEach { stores.remove(it)?.clear() }
    }

    /** Number of live stores; for tests. */
    val size: Int get() = stores.size

    override fun onCleared() {
        clearAll()
    }

    private fun clearAll() {
        stores.values.forEach(ViewModelStore::clear)
        stores.clear()
    }
}
