package com.pirlruc.medsilo.domain.lab

import java.math.BigDecimal

/**
 * Cleans and checks the text of a [LabResultDraft]. Stored decimals are plain: an optional `-`, at most 15 integer
 * digits, and at most 9 fraction digits after a `.`. No exponent, no thousands separator. Total.
 */
object LabResultValidator {
    /** Longest row name kept. */
    const val MAX_NAME: Int = 80

    /** Longest unit text kept. */
    const val MAX_UNIT: Int = 24

    /** Most rows one report may hold. */
    const val MAX_ROWS: Int = 300

    private const val MAX_INT_DIGITS = 15
    private const val MAX_FRACTION_DIGITS = 9

    /** [draft] with whitespace trimmed and a lone decimal comma turned into a point. Never changes the meaning. */
    fun clean(draft: LabResultDraft): LabResultDraft = draft.copy(
        rawName = tidy(draft.rawName),
        unit = tidy(draft.unit),
        value = number(draft.value),
        referenceLow = draft.referenceLow?.let(::number),
        referenceHigh = draft.referenceHigh?.let(::number),
    )

    /** Everything wrong with [draft] (call [clean] first). Empty means the draft can be saved. */
    fun check(draft: LabResultDraft, catalogue: AnalyteCatalogue = AnalyteCatalogue.default): Set<LabIssue> {
        val issues = mutableSetOf<LabIssue>()
        if (draft.rawName.isBlank()) issues += LabIssue.NAME_BLANK
        if (draft.rawName.length > MAX_NAME) issues += LabIssue.NAME_TOO_LONG
        if (decimal(draft.value) == null) issues += LabIssue.VALUE_INVALID
        if (draft.unit.length > MAX_UNIT) issues += LabIssue.UNIT_TOO_LONG
        if (draft.analyteId != null && catalogue.byId(draft.analyteId) == null) issues += LabIssue.ANALYTE_UNKNOWN
        issues += rangeIssues(draft)
        return issues
    }

    /** [LabIssue.TOO_MANY_ROWS] when a report holds more than [MAX_ROWS] rows, else nothing. */
    fun checkBatch(drafts: List<LabResultDraft>): Set<LabIssue> = if (drafts.size > MAX_ROWS) setOf(LabIssue.TOO_MANY_ROWS) else emptySet()

    /** The result a clean, valid [draft] stands for, or null when [check] would report anything. */
    fun toResult(
        draft: LabResultDraft,
        id: String,
        recordId: String,
        attachmentId: String?,
        sortOrder: Int,
        catalogue: AnalyteCatalogue = AnalyteCatalogue.default,
    ): LabResult? {
        val value = decimal(draft.value) ?: return null
        if (check(draft, catalogue).isNotEmpty()) return null
        val low = draft.referenceLow?.let(::decimal)
        val high = draft.referenceHigh?.let(::decimal)
        val reference =
            if (low == null && high == null) {
                null
            } else {
                ReferenceRange(low, high, draft.referenceLowOpen, draft.referenceHighOpen, printed(draft))
            }
        return LabResult(
            id, recordId, attachmentId, sortOrder, draft.analyteId, draft.rawName, draft.comparator, value, draft.unit, reference,
        )
    }

    private fun printed(draft: LabResultDraft): String = "${draft.referenceLow.orEmpty()} - ${draft.referenceHigh.orEmpty()}".trim()

    private fun rangeIssues(draft: LabResultDraft): Set<LabIssue> {
        val low = draft.referenceLow?.let(::decimal)
        val high = draft.referenceHigh?.let(::decimal)
        val badText = (draft.referenceLow != null && low == null) || (draft.referenceHigh != null && high == null)
        return when {
            badText -> setOf(LabIssue.RANGE_INVALID)
            low != null && high != null && low > high -> setOf(LabIssue.RANGE_INVERTED)
            else -> emptySet()
        }
    }

    private fun tidy(text: String): String = text.map {
        if (it.isWhitespace() ||
            it.isISOControl()
        ) {
            ' '
        } else {
            it
        }
    }.joinToString("").trim().replace(SPACES, " ")

    private fun number(text: String): String {
        val trimmed = tidy(text)
        return if (trimmed.count { it == ',' } == 1 && '.' !in trimmed) trimmed.replace(',', '.') else trimmed
    }

    /** The plain decimal in [text], or null. Digits are validated before [BigDecimal] sees them. */
    private fun decimal(text: String): BigDecimal? {
        val body = text.removePrefix("-")
        val parts = body.split('.')
        val digits = parts.all { part -> part.isNotEmpty() && part.all { it in '0'..'9' } }
        val shape = parts.size <= 2 && parts[0].length <= MAX_INT_DIGITS && (parts.getOrNull(1)?.length ?: 0) <= MAX_FRACTION_DIGITS
        return if (digits && shape) BigDecimal(text) else null
    }

    private val SPACES = Regex(" {2,}")
}
