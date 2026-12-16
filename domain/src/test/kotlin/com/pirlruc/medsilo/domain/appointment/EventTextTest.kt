package com.pirlruc.medsilo.domain.appointment

import io.kotest.property.Arb
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class EventTextTest {
    private val en = EventLabels("Appointment", "With:")
    private val pt = EventLabels("Compromisso", "Com:")

    private fun appointment(share: EventShare = EventShare(), reminder: ReminderChoice = ReminderChoice.NONE, time: AppointmentTime = AppointmentFixtures.timed()) = AppointmentFixtures.appointment(time = time).copy(
        reason = "R-reason",
        provider = "P-provider",
        place = "L-place",
        prepNotes = "N-notes",
        share = share,
        reminder = reminder,
    )

    @Test
    fun theDefaultIsTheLabelAloneInBothLanguages() {
        assertEquals(EventText("Appointment", null, null, false), EventText.of(appointment(), en))
        assertEquals(EventText("Compromisso", null, null, false), EventText.of(appointment(), pt))
        assertEquals(listOf("Compromisso"), EventText.of(appointment(), pt).lines())
    }

    @Test
    fun eachOptInAddsExactlyItsField() {
        assertEquals(EventText("R-reason", null, null, false), EventText.of(appointment(EventShare(reason = true)), en))
        assertEquals(EventText("Appointment", null, "With: P-provider", false), EventText.of(appointment(EventShare(provider = true)), en))
        assertEquals(EventText("Appointment", "L-place", null, false), EventText.of(appointment(EventShare(place = true)), en))
        assertEquals(EventText("Appointment", null, "N-notes", false), EventText.of(appointment(EventShare(notes = true)), en))
        assertEquals(EventText("Own", null, null, false), EventText.of(appointment(EventShare(ownTitle = "  Own  ")), en))
    }

    @Test
    fun theOwnTitleWinsAndASharedReasonMovesToTheDescription() {
        val text = EventText.of(appointment(EventShare(reason = true, provider = true, notes = true, ownTitle = "Own")), en)
        assertEquals("Own", text.title)
        assertEquals("R-reason\nWith: P-provider\nN-notes", text.description)
        assertEquals(listOf("Own", "R-reason", "With: P-provider", "N-notes"), text.lines())
    }

    @Test
    fun blankFieldsAreLeftOutEvenWhenShared() {
        val text = EventText.build(EventShare(true, true, true, true, "  "), " ", "", null, "\n", ReminderChoice.NONE, en)
        assertEquals(EventText("Appointment", null, null, false), text)
        assertNull(text.location)
    }

    @Test
    fun linesPutTheLocationBetweenTheTitleAndTheDescription() {
        val text = EventText.of(appointment(EventShare(place = true, notes = true)), en)
        assertEquals(listOf("Appointment", "L-place", "N-notes"), text.lines())
    }

    @Test
    fun aReminderIsPartOfTheConsentButATimeIsNot() {
        val base = EventText.of(appointment(), en)
        val reminded = EventText.of(appointment(reminder = ReminderChoice.ONE_HOUR), en)
        assertFalse(base.reminderSet)
        assertTrue(reminded.reminderSet)
        assertNotEquals(base.hash(), reminded.hash())
        val later = appointment(time = AppointmentFixtures.timed(LocalDate.of(2027, 1, 2), 900, 90))
        assertEquals(base.hash(), EventText.of(later, en).hash())
        assertEquals(base.hash(), EventText.of(appointment(time = AppointmentTime.AllDay(LocalDate.of(2026, 9, 9), AppointmentFixtures.lisbon)), en).hash())
    }

    @Test
    fun theHashIsStableAndAnEmptyFieldEqualsANullOne() {
        assertEquals(64, EventText("T", null, null, false).hash().length)
        assertEquals(EventText("T", null, null, false).hash(), EventText("T", "", "", false).hash())
        assertEquals(EventText("T", "a", null, false).hash(), EventText("T", "a", null, false).hash())
        assertTrue(EventText("T", null, null, false).hash().all { it in "0123456789abcdef" })
    }

    @Test
    fun theHashChangesWithAnyLineAndLinesCannotBeShifted() {
        val hashes = listOf(
            EventText("T", null, null, false),
            EventText("U", null, null, false),
            EventText("T", "L", null, false),
            EventText("T", null, "L", false),
            EventText("T", "L", "D", false),
            EventText("TL", null, "D", false),
            EventText("T", "LD", null, false),
            EventText("T", null, null, true),
        ).map { it.hash() }
        assertEquals(hashes.size, hashes.toSet().size)
    }

    @Test
    fun noFieldOrParameterCarriesAPersonName() {
        val classes = listOf(Appointment::class.java, EventShare::class.java, EventLabels::class.java, EventText::class.java)
        classes.flatMap { it.declaredFields.toList() }.forEach { assertFalse(it.name.contains("name", ignoreCase = true), it.name) }
        val companion = EventText.Companion::class.java.declaredMethods.filter { it.name == "of" || it.name == "build" }
        assertEquals(setOf("of", "build"), companion.map { it.name }.toSet())
        val allowed = setOf(Appointment::class.java, EventLabels::class.java, EventShare::class.java, ReminderChoice::class.java, String::class.java)
        companion.flatMap { it.parameterTypes.toList() }.forEach { assertTrue(it in allowed, it.name) }
        // build takes the free text of exactly four appointment fields: reason, provider, place, notes.
        assertEquals(4, companion.single { it.name == "build" }.parameterTypes.count { it == String::class.java })
    }

    @Test
    fun onlyOptedInTextEverAppearsInTheLinesWhateverTheMask(): Unit = runBlocking {
        val owns = Arb.element<String?>(null, "O-own")
        checkAll(Arb.int(0, EventShare.ALL), owns, Arb.boolean()) { mask, own, remind ->
            val share = EventShare.fromMask(mask, own)!!
            val text = EventText.of(appointment(share, if (remind) ReminderChoice.ONE_DAY else ReminderChoice.NONE), en)
            val shown = text.lines().joinToString("\n")
            assertEquals(share.reason, "R-reason" in shown)
            assertEquals(share.provider, "P-provider" in shown)
            assertEquals(share.place, "L-place" in shown)
            assertEquals(share.notes, "N-notes" in shown)
            assertEquals(own != null, "O-own" in shown)
            assertEquals(remind, text.reminderSet)
            assertTrue(text.lines().isNotEmpty())
        }
    }
}
