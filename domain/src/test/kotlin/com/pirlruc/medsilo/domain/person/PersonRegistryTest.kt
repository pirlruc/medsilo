package com.pirlruc.medsilo.domain.person

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PersonRegistryTest {
    @Test
    fun theOwnerKeepsTheOriginalDatabaseFileAndOtherFilesFollowTheId() {
        assertEquals("medsilo.db", PersonRegistry.fileName("default"))
        assertEquals("medsilo-0123456789abcdef.db", PersonRegistry.fileName("0123456789abcdef"))
        assertEquals(PersonRecord("default", "medsilo.db", "Me"), PersonRegistry.owner())
        assertEquals(PersonRegistry.DEFAULT_ID, PersonSelection().id)
    }

    @Test
    fun containsLooksUpById() {
        val rows = listOf(PersonRegistry.owner())
        assertTrue(PersonRegistry.contains(rows, "default"))
        assertFalse(PersonRegistry.contains(rows, "0123456789abcdef"))
    }
}
