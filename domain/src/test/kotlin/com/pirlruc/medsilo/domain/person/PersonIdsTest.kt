package com.pirlruc.medsilo.domain.person

import com.pirlruc.medsilo.domain.reminder.Alias
import com.pirlruc.medsilo.domain.reminder.CodecResult
import com.pirlruc.medsilo.domain.reminder.PersonRules
import com.pirlruc.medsilo.domain.reminder.ReminderRules
import com.pirlruc.medsilo.domain.reminder.RulesCodec
import java.security.SecureRandom
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PersonIdsTest {
    private val random = SecureRandom()

    @Test
    fun anIdIsSixteenLowercaseHexCharacters() {
        repeat(200) {
            val id = PersonIds.fresh(random) { false }
            assertEquals(16, id.length)
            assertTrue(id.all { it in '0'..'9' || it in 'a'..'f' }, id)
            assertTrue(PersonIds.isValid(id))
        }
        assertFalse(PersonIds.isValid("default"))
        assertFalse(PersonIds.isValid("0123456789ABCDEF"))
        assertFalse(PersonIds.isValid("0123456789abcdeg"))
        assertNotEquals(PersonIds.fresh(random) { false }, PersonIds.fresh(random) { false })
    }

    @Test
    fun theIdSurvivesTheReminderRulesCodecAndTheAttachmentPathRule() {
        val id = PersonIds.fresh(random) { false }
        val rules = ReminderRules(listOf(PersonRules("0123456789abcdef0123456789abcdef", id, emptyList(), emptyList(), emptySet())))
        val decoded = RulesCodec.decode(RulesCodec.encode(rules)) as CodecResult.Ok
        assertEquals(0, decoded.skipped)
        assertEquals(listOf(id), decoded.value.persons.map { it.personId })
        assertTrue(Alias.personIdValid(id))
        assertTrue(id.all { it.isLetterOrDigit() })
    }

    @Test
    fun aCollisionDrawsAgainAndNeverReturnsATakenId() {
        val seen = mutableListOf<String>()
        val id = PersonIds.fresh(random) { candidate ->
            seen += candidate
            seen.size < 4
        }
        assertEquals(4, seen.size)
        assertEquals(seen.last(), id)
    }

    @Test
    fun anEndlessCollisionFailsInsteadOfLooping() {
        assertThrows(IllegalStateException::class.java) { PersonIds.fresh(random) { true } }
    }
}
