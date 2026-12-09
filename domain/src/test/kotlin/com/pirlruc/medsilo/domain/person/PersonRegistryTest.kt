package com.pirlruc.medsilo.domain.person

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PersonRegistryTest {
    @Test
    fun ownerKeepsTheOriginalDatabaseFile() {
        assertEquals("medsilo.db", PersonRegistry.decode("").single().fileName)
        val rewritten = PersonRegistry.decode("default|moved.db|Me\nanna|elsewhere.db|Anna\n")
        assertEquals("medsilo.db", rewritten.first { it.id == "default" }.fileName)
        assertEquals("medsilo-anna.db", rewritten.first { it.id == "anna" }.fileName)
        val added = checkNotNull(PersonRegistry.add(PersonRegistry.missing(), "Anna"))
        assertEquals("medsilo-anna.db", added.fileName)
        assertEquals("medsilo.db", PersonRegistry.fileName("default"))
        assertNull(PersonRegistry.add(listOf(added), "Anna"))
        val roundTrip = PersonRegistry.decode(PersonRegistry.encode(PersonRegistry.missing() + added))
        assertTrue(roundTrip.any { it.id == "default" && it.fileName == "medsilo.db" })
        assertTrue(PersonRegistry.contains(roundTrip, "anna"))
        assertFalse(PersonRegistry.contains(roundTrip, "bob"))
    }

    @Test
    fun removeRefusesTheOwnerAndUnknownPeople() {
        val anna = checkNotNull(PersonRegistry.add(PersonRegistry.missing(), "Anna"))
        val rows = PersonRegistry.missing() + anna
        assertEquals(listOf("default"), PersonRegistry.remove(rows, "anna")?.map { it.id })
        assertNull(PersonRegistry.remove(rows, "default"))
        assertNull(PersonRegistry.remove(rows, "ghost"))
        assertEquals(PersonRegistry.DEFAULT_ID, PersonSelection().id)
    }

    @Test
    fun decodeSkipsCommentsAndMalformedLinesAndAddsTheOwner() {
        assertEquals("default", PersonRegistry.decode("# only a comment\n\n").single().id)
        assertEquals("default", PersonRegistry.decode("bad line\n|x|y\nbad id!|f|l\n").single().id)
        val rows = PersonRegistry.decode("# c\nanna|x|\nnoparts\n")
        assertEquals(listOf("default", "anna"), rows.map { it.id })
        assertEquals("anna", rows[1].label)
    }

    @Test
    fun addRejectsEmptyOwnerAndDuplicateIdsAndSanitizesLabels() {
        val base = PersonRegistry.missing()
        assertNull(PersonRegistry.add(base, "   "))
        assertNull(PersonRegistry.add(base, "!!!"))
        assertNull(PersonRegistry.add(base, "Default"))
        val long = checkNotNull(PersonRegistry.add(base, "A".repeat(40)))
        assertEquals(16, long.id.length)
        val piped = checkNotNull(PersonRegistry.add(base, "Mary|Jane"))
        assertEquals("maryjane", piped.id)
        val text = PersonRegistry.encode(base + piped)
        assertEquals("Mary Jane", PersonRegistry.decode(text).last().label)
    }
}
