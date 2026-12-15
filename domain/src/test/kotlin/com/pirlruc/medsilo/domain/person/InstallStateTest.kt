package com.pirlruc.medsilo.domain.person

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class InstallStateTest {
    @Test
    fun everyCombinationHasOneState() {
        assertEquals(InstallState.FRESH, InstallState.classify(provisioned = false, hasPeopleSlot = false, leftovers = false))
        assertEquals(InstallState.KEYS_LOST, InstallState.classify(provisioned = false, hasPeopleSlot = false, leftovers = true))
        assertEquals(InstallState.KEYS_LOST, InstallState.classify(provisioned = false, hasPeopleSlot = true, leftovers = true))
        assertEquals(InstallState.OLD_INSTALL, InstallState.classify(provisioned = true, hasPeopleSlot = false, leftovers = true))
        assertEquals(InstallState.OLD_INSTALL, InstallState.classify(provisioned = true, hasPeopleSlot = false, leftovers = false))
        assertEquals(InstallState.READY, InstallState.classify(provisioned = true, hasPeopleSlot = true, leftovers = true))
    }

    @Test
    fun onlyTheTwoRefusalsAreBlocked() {
        assertEquals(setOf(InstallState.OLD_INSTALL, InstallState.KEYS_LOST), InstallState.entries.filter { it.blocked }.toSet())
        assertFalse(InstallState.READY.blocked)
        assertTrue(InstallState.KEYS_LOST.blocked)
    }
}
