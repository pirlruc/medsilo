package com.pirlruc.medsilo.domain.person

import com.pirlruc.medsilo.domain.lock.SlotStore
import com.pirlruc.medsilo.domain.lock.Slots
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

private class FakeSlots : SlotStore {
    val slots = LinkedHashMap<String, ByteArray>()
    val unreadable = mutableSetOf<String>()
    var failWrites = false

    override fun read(slot: String): ByteArray? = if (slot in unreadable) null else slots[slot]?.copyOf()

    override fun present(slot: String): Boolean = slots.containsKey(slot)

    override fun commit(changes: Map<String, ByteArray?>): Boolean {
        if (failWrites) return false
        changes.forEach { (slot, value) -> if (value == null) slots.remove(slot) else slots[slot] = value }
        return true
    }

    override fun names(): Set<String> = slots.keys.toSet()

    override fun sync(): Boolean = true
}

class PeopleStoreTest {
    private val store = FakeSlots()
    private val people = PeopleStore(store)
    private val a = "0123456789abcdef"
    private val b = "fedcba9876543210"

    private fun put(vararg ids: String) {
        val rows = ids.map { PersonRecord(it, PersonRegistry.fileName(it), "Name $it") }
        store.slots[Slots.PEOPLE] = checkNotNull(PeopleCodec.encode(rows)).toByteArray()
    }

    @Test
    fun anAbsentSlotIsMissingNeverEmpty() {
        assertTrue(people.read() === PeopleState.Missing)
    }

    @Test
    fun aReadableSlotIsReadyAndAnythingElseIsUnreadable() {
        put(a, b)
        assertEquals(listOf(a, b), (people.read() as PeopleState.Ready).rows.map { it.id })
        store.unreadable += Slots.PEOPLE
        assertTrue(people.read() === PeopleState.Unreadable)
        store.unreadable.clear()
        store.slots[Slots.PEOPLE] = "garbage".toByteArray()
        assertTrue(people.read() === PeopleState.Unreadable)
        store.slots[Slots.PEOPLE] = byteArrayOf(0x6d, 0xC3.toByte())
        assertTrue(people.read() === PeopleState.Unreadable)
    }

    @Test
    fun keyedIdsListEveryKeySlotExceptTheOwnerWithoutReadingAny() {
        listOf("vault.default", "vault.$b", "vault.$a", "lock.pin", Slots.PEOPLE).forEach { store.slots[it] = byteArrayOf(1) }
        store.unreadable += "vault.$a"
        assertEquals(listOf(a, b), people.keyedIds())
    }

    @Test
    fun removeDropsOneRowAndIsSafeToRepeat() {
        put(a, b)
        assertTrue(people.remove(a))
        assertEquals(listOf(b), (people.read() as PeopleState.Ready).rows.map { it.id })
        assertTrue(people.remove(a))
        assertFalse(people.remove("default"))
    }

    @Test
    fun removeRefusesWhenTheRegistryIsNotReadyOrTheWriteFails() {
        assertFalse(people.remove(a))
        store.slots[Slots.PEOPLE] = "garbage".toByteArray()
        assertFalse(people.remove(a))
        assertEquals("garbage", store.slots.getValue(Slots.PEOPLE).decodeToString())
        put(a)
        store.failWrites = true
        assertFalse(people.remove(a))
        assertEquals(listOf(a), (people.read() as PeopleState.Ready).rows.map { it.id })
    }
}
