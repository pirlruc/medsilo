package com.pirlruc.medsilo.domain.record

import java.text.Normalizer
import java.time.LocalDate

/** What the person entered. [RecordValidator.clean] makes it storable. */
data class RecordDraft(
    val title: String,
    val dateEpochDay: Long,
    val provider: String? = null,
    val notes: String? = null,
    val details: RecordDetails = RecordDetails.Other,
    val tags: List<String> = emptyList(),
)

/** One reason a draft cannot be stored. The UI maps each to a message. */
enum class RecordIssue {
    TITLE_EMPTY,
    TITLE_TOO_LONG,
    FIELD_TOO_LONG,
    NOTES_TOO_LONG,
    DATE_OUT_OF_RANGE,
    END_BEFORE_START,
    TOO_MANY_TAGS,
    TAG_INVALID,
}

/** Normalization and limits of one record's text. Pure; the repository calls both functions. */
object RecordValidator {
    const val MAX_TITLE: Int = 200
    const val MAX_FIELD: Int = 120
    const val MAX_NOTES: Int = 10_000
    const val MAX_TAGS: Int = 20
    const val MAX_TAG: Int = 40
    val MIN_DAY: Long = LocalDate.of(1900, 1, 1).toEpochDay()
    val MAX_DAY: Long = LocalDate.of(2100, 12, 31).toEpochDay()

    /** NFC key of a tag name so "Café" and "CAFÉ" are one tag. Case folding uses the upper-then-lower round trip. */
    fun tagKey(name: String): String = Normalizer.normalize(name.trim(), Normalizer.Form.NFC).uppercase().lowercase()

    /** [draft] with text trimmed to NFC, blank optional fields null, and tags de-duplicated by [tagKey]. */
    fun clean(draft: RecordDraft): RecordDraft = draft.copy(
        title = text(draft.title),
        provider = optional(draft.provider),
        notes = optional(draft.notes),
        details = cleanDetails(draft.details),
        tags = draft.tags.map(::text).filter { it.isNotEmpty() }.distinctBy(::tagKey),
    )

    /** Issues of an already [clean]ed draft; empty means it can be stored. */
    fun check(draft: RecordDraft): Set<RecordIssue> = buildSet {
        if (draft.title.isEmpty()) add(RecordIssue.TITLE_EMPTY)
        if (draft.title.length > MAX_TITLE) add(RecordIssue.TITLE_TOO_LONG)
        if (draft.dateEpochDay !in MIN_DAY..MAX_DAY) add(RecordIssue.DATE_OUT_OF_RANGE)
        if (draft.notes.orEmpty().length > MAX_NOTES) add(RecordIssue.NOTES_TOO_LONG)
        if (fields(draft).any { it.length > MAX_FIELD }) add(RecordIssue.FIELD_TOO_LONG)
        addAll(checkEnd(draft))
        addAll(checkTags(draft.tags))
    }

    private fun fields(draft: RecordDraft): List<String> = listOfNotNull(draft.provider) + when (val details = draft.details) {
        RecordDetails.Other, RecordDetails.LabPanel, is RecordDetails.SickLeave -> emptyList()
        is RecordDetails.Consultation -> listOfNotNull(details.specialty, details.clinician)
        is RecordDetails.Exam -> listOfNotNull(details.examKind)
        is RecordDetails.Vaccine -> listOfNotNull(details.doseLabel, details.lotNumber)
    }

    private fun checkEnd(draft: RecordDraft): Set<RecordIssue> {
        val end = (draft.details as? RecordDetails.SickLeave)?.endEpochDay ?: return emptySet()
        return when {
            end !in MIN_DAY..MAX_DAY -> setOf(RecordIssue.DATE_OUT_OF_RANGE)
            end < draft.dateEpochDay -> setOf(RecordIssue.END_BEFORE_START)
            else -> emptySet()
        }
    }

    private fun checkTags(tags: List<String>): Set<RecordIssue> = buildSet {
        if (tags.size > MAX_TAGS) add(RecordIssue.TOO_MANY_TAGS)
        if (tags.any { it.length > MAX_TAG || it.any(Char::isISOControl) }) add(RecordIssue.TAG_INVALID)
    }

    private fun cleanDetails(details: RecordDetails): RecordDetails = when (details) {
        RecordDetails.Other, RecordDetails.LabPanel, is RecordDetails.SickLeave -> details
        is RecordDetails.Consultation -> RecordDetails.Consultation(optional(details.specialty), optional(details.clinician))
        is RecordDetails.Exam -> RecordDetails.Exam(optional(details.examKind))
        is RecordDetails.Vaccine -> RecordDetails.Vaccine(optional(details.doseLabel), optional(details.lotNumber))
    }

    private fun text(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFC).trim()

    private fun optional(value: String?): String? = value?.let(::text)?.takeIf { it.isNotEmpty() }
}
