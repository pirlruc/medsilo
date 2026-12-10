package com.pirlruc.medsilo.domain.record

import java.time.LocalDate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class RecordValidatorTest {
    private val day = LocalDate.of(2026, 3, 4).toEpochDay()

    private fun draft(
        title: String = "Checkup",
        date: Long = day,
        provider: String? = null,
        notes: String? = null,
        details: RecordDetails = RecordDetails.Other,
        tags: List<String> = emptyList(),
    ) = RecordDraft(title, date, provider, notes, details, tags)

    private fun issues(draft: RecordDraft) = RecordValidator.check(RecordValidator.clean(draft))

    @Test
    fun aPlainDraftIsValid() {
        assertEquals(emptySet<RecordIssue>(), issues(draft()))
    }

    @Test
    fun cleanTrimsNormalizesAndDropsBlanks() {
        val cleaned = RecordValidator.clean(draft(title = "  Café ", provider = "   ", notes = " n ", tags = listOf(" A ", "a", "", "Café", "CAFÉ")))
        assertEquals("Café", cleaned.title)
        assertNull(cleaned.provider)
        assertEquals("n", cleaned.notes)
        assertEquals(listOf("A", "Café"), cleaned.tags)
        assertEquals("cafe", RecordValidator.tagKey(" Cafe "))
        assertEquals("strasse", RecordValidator.tagKey("Straße"))
    }

    @Test
    fun cleanTidiesTypeSpecificFields() {
        assertEquals(RecordDetails.Consultation("Cardio", null), RecordValidator.clean(draft(details = RecordDetails.Consultation(" Cardio ", " "))).details)
        assertEquals(RecordDetails.Exam(null), RecordValidator.clean(draft(details = RecordDetails.Exam(""))).details)
        assertEquals(RecordDetails.Vaccine("2", "L1"), RecordValidator.clean(draft(details = RecordDetails.Vaccine(" 2", "L1 "))).details)
        assertEquals(RecordDetails.SickLeave(day), RecordValidator.clean(draft(details = RecordDetails.SickLeave(day))).details)
        assertEquals(RecordDetails.Other, RecordValidator.clean(draft()).details)
        assertEquals(RecordDetails.LabPanel, RecordValidator.clean(draft(details = RecordDetails.LabPanel)).details)
        assertEquals(emptySet<RecordIssue>(), issues(draft(details = RecordDetails.LabPanel)))
    }

    @Test
    fun titleAndDateAndNotesLimits() {
        assertEquals(setOf(RecordIssue.TITLE_EMPTY), issues(draft(title = "  ")))
        assertEquals(setOf(RecordIssue.TITLE_TOO_LONG), issues(draft(title = "x".repeat(201))))
        assertEquals(setOf(RecordIssue.DATE_OUT_OF_RANGE), issues(draft(date = RecordValidator.MIN_DAY - 1)))
        assertEquals(setOf(RecordIssue.DATE_OUT_OF_RANGE), issues(draft(date = RecordValidator.MAX_DAY + 1)))
        assertEquals(emptySet<RecordIssue>(), issues(draft(date = RecordValidator.MAX_DAY)))
        assertEquals(setOf(RecordIssue.NOTES_TOO_LONG), issues(draft(notes = "n".repeat(10_001))))
    }

    @Test
    fun fieldLengthsAreCheckedForEveryType() {
        val long = "f".repeat(121)
        assertEquals(setOf(RecordIssue.FIELD_TOO_LONG), issues(draft(provider = long)))
        assertEquals(setOf(RecordIssue.FIELD_TOO_LONG), issues(draft(details = RecordDetails.Consultation(long, null))))
        assertEquals(setOf(RecordIssue.FIELD_TOO_LONG), issues(draft(details = RecordDetails.Consultation(null, long))))
        assertEquals(setOf(RecordIssue.FIELD_TOO_LONG), issues(draft(details = RecordDetails.Exam(long))))
        assertEquals(setOf(RecordIssue.FIELD_TOO_LONG), issues(draft(details = RecordDetails.Vaccine(long, null))))
        assertEquals(setOf(RecordIssue.FIELD_TOO_LONG), issues(draft(details = RecordDetails.Vaccine(null, long))))
    }

    @Test
    fun sickLeaveEndMustBeInRangeAndNotBeforeTheStart() {
        assertEquals(emptySet<RecordIssue>(), issues(draft(details = RecordDetails.SickLeave(day))))
        assertEquals(emptySet<RecordIssue>(), issues(draft(details = RecordDetails.SickLeave(null))))
        assertEquals(setOf(RecordIssue.END_BEFORE_START), issues(draft(details = RecordDetails.SickLeave(day - 1))))
        assertEquals(setOf(RecordIssue.DATE_OUT_OF_RANGE), issues(draft(details = RecordDetails.SickLeave(RecordValidator.MAX_DAY + 1))))
    }

    @Test
    fun tagLimits() {
        assertEquals(setOf(RecordIssue.TOO_MANY_TAGS), issues(draft(tags = (1..21).map { "t$it" })))
        assertEquals(setOf(RecordIssue.TAG_INVALID), issues(draft(tags = listOf("t".repeat(41)))))
        assertEquals(setOf(RecordIssue.TAG_INVALID), issues(draft(tags = listOf("a\nb"))))
        assertEquals(emptySet<RecordIssue>(), issues(draft(tags = listOf("t".repeat(40)))))
    }
}
