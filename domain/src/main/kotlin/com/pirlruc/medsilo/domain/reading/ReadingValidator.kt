package com.pirlruc.medsilo.domain.reading

import com.pirlruc.medsilo.domain.lab.AnalyteCatalogue
import java.math.BigDecimal
import java.time.Instant

/** What is wrong with a [ReadingDraft]. [VALUE_IMPLAUSIBLE] only asks the person to check the number and unit. */
enum class ReadingIssue {
    VALUE_INVALID,
    VALUE_IMPLAUSIBLE,
    VALUE2_INVALID,
    DIASTOLIC_NOT_BELOW_SYSTOLIC,
    UNIT_UNKNOWN,
    TIME_IN_FUTURE,
    CONTEXT_NOT_ALLOWED,
    TOO_MANY_ROWS,
    SOURCE_KEY_INVALID,
}

/**
 * Cleans and checks the text of a [ReadingDraft]. Decimals are plain: digits, at most one `.`, at most 15 integer
 * digits and 9 fraction digits, positive. Plausibility limits only guard against a typo or a wrong unit; they never
 * say a reading is high or low. Total.
 */
object ReadingValidator {
    /** Most rows one import may hold. */
    const val MAX_IMPORT_ROWS: Int = 50_000

    /** Longest source key kept. */
    const val MAX_SOURCE_KEY: Int = 1_024

    private const val FUTURE_TOLERANCE_SEC = 300L
    private const val MAX_INT_DIGITS = 15
    private const val MAX_FRACTION_DIGITS = 9
    private const val GLUCOSE_SCALE = 3
    private const val PRESSURE_SCALE = 1
    private const val WEIGHT_SCALE = 3
    private const val CONVERT_SCALE = 4
    private const val GLUCOSE_ID = "glucose"
    private const val PRESSURE_UNIT = "mmHg"
    private const val WEIGHT_UNIT = "kg"
    private val SYSTOLIC = BigDecimal(30)..BigDecimal(300)
    private val DIASTOLIC = BigDecimal(20)..BigDecimal(200)
    private val WEIGHT = BigDecimal(2)..BigDecimal(500)
    private val SPACES = Regex("\\s+")

    /** [draft] with whitespace trimmed and a lone decimal comma turned into a point. Never changes the meaning. */
    fun clean(draft: ReadingDraft): ReadingDraft = draft.copy(
        value = number(draft.value),
        value2 = draft.value2?.let(::number),
        unit = draft.unit.trim().replace(SPACES, " "),
    )

    /** Everything wrong with [draft] at time [now] (call [clean] first). Empty means the draft can be saved. */
    fun check(draft: ReadingDraft, now: Instant, catalogue: AnalyteCatalogue = AnalyteCatalogue.default): Set<ReadingIssue> {
        val issues = mutableSetOf<ReadingIssue>()
        issues += when (draft.kind) {
            ReadingKind.GLUCOSE -> glucoseIssues(draft, catalogue)
            ReadingKind.BLOOD_PRESSURE -> pressureIssues(draft)
            ReadingKind.WEIGHT -> weightIssues(draft)
        }
        if (draft.measuredAt.epochSecond > now.epochSecond + FUTURE_TOLERANCE_SEC) issues += ReadingIssue.TIME_IN_FUTURE
        if (draft.kind != ReadingKind.GLUCOSE && draft.context != null) issues += ReadingIssue.CONTEXT_NOT_ALLOWED
        return issues
    }

    /** [check] plus [ReadingIssue.SOURCE_KEY_INVALID] when the key of an imported [draft] is null, blank or over [MAX_SOURCE_KEY] characters. */
    fun checkImported(draft: ReadingDraft, now: Instant, catalogue: AnalyteCatalogue = AnalyteCatalogue.default): Set<ReadingIssue> {
        val key = draft.sourceKey
        val bad = key == null || key.isBlank() || key.length > MAX_SOURCE_KEY
        return check(draft, now, catalogue) + if (bad) setOf(ReadingIssue.SOURCE_KEY_INVALID) else emptySet()
    }

    /** [ReadingIssue.TOO_MANY_ROWS] when an import holds more than [MAX_IMPORT_ROWS] rows, else nothing. */
    fun checkBatch(drafts: List<ReadingDraft>): Set<ReadingIssue> =
        if (drafts.size > MAX_IMPORT_ROWS) setOf(ReadingIssue.TOO_MANY_ROWS) else emptySet()

    /** The reading a clean, valid [draft] stands for, or null when [check] would report anything. */
    fun toReading(
        draft: ReadingDraft,
        id: String,
        source: ReadingSource,
        batchId: String?,
        now: Instant,
        catalogue: AnalyteCatalogue = AnalyteCatalogue.default,
    ): Reading? {
        if (check(draft, now, catalogue).isNotEmpty()) return null
        val value = decimal(draft.value, MAX_FRACTION_DIGITS) ?: return null
        val value2 = draft.value2?.let { decimal(it, MAX_FRACTION_DIGITS) }
        return Reading(
            id, draft.kind, draft.measuredAt, draft.zoneOffsetSec, value, value2, draft.unit, draft.context, source, draft.sourceKey,
            batchId,
        )
    }

    private fun glucoseIssues(draft: ReadingDraft, catalogue: AnalyteCatalogue): Set<ReadingIssue> {
        val analyte = catalogue.byId(GLUCOSE_ID)
        val unit = analyte?.let { catalogue.unitOf(it, draft.unit) }
        val value = decimal(draft.value, GLUCOSE_SCALE)
        val issues = mutableSetOf<ReadingIssue>()
        if (unit == null) issues += ReadingIssue.UNIT_UNKNOWN
        if (value == null) issues += ReadingIssue.VALUE_INVALID
        if (draft.value2 != null) issues += ReadingIssue.VALUE2_INVALID
        if (unit != null && value != null) {
            val plausible = analyte.plausible
            if (plausible != null && unit.toCanonical.toCanonical(value, CONVERT_SCALE) !in plausible) {
                issues += ReadingIssue.VALUE_IMPLAUSIBLE
            }
        }
        return issues
    }

    private fun pressureIssues(draft: ReadingDraft): Set<ReadingIssue> {
        val systolic = decimal(draft.value, PRESSURE_SCALE)
        val diastolic = draft.value2?.let { decimal(it, PRESSURE_SCALE) }
        val issues = mutableSetOf<ReadingIssue>()
        if (!draft.unit.equals(PRESSURE_UNIT, ignoreCase = true)) issues += ReadingIssue.UNIT_UNKNOWN
        if (systolic == null) issues += ReadingIssue.VALUE_INVALID
        if (diastolic == null) issues += ReadingIssue.VALUE2_INVALID
        if (outside(systolic, SYSTOLIC) || outside(diastolic, DIASTOLIC)) issues += ReadingIssue.VALUE_IMPLAUSIBLE
        if (systolic != null && diastolic != null && diastolic >= systolic) issues += ReadingIssue.DIASTOLIC_NOT_BELOW_SYSTOLIC
        return issues
    }

    private fun outside(value: BigDecimal?, range: ClosedRange<BigDecimal>): Boolean = value != null && value !in range

    private fun weightIssues(draft: ReadingDraft): Set<ReadingIssue> {
        val value = decimal(draft.value, WEIGHT_SCALE)
        val issues = mutableSetOf<ReadingIssue>()
        if (!draft.unit.equals(WEIGHT_UNIT, ignoreCase = true)) issues += ReadingIssue.UNIT_UNKNOWN
        if (value == null) issues += ReadingIssue.VALUE_INVALID
        if (draft.value2 != null) issues += ReadingIssue.VALUE2_INVALID
        if (outside(value, WEIGHT)) issues += ReadingIssue.VALUE_IMPLAUSIBLE
        return issues
    }

    private fun number(text: String): String {
        val trimmed = text.trim().replace(SPACES, " ")
        return if (trimmed.count { it == ',' } == 1 && '.' !in trimmed) trimmed.replace(',', '.') else trimmed
    }

    /** The positive plain decimal in [text] with at most [maxScale] significant fraction digits, or null. */
    private fun decimal(text: String, maxScale: Int): BigDecimal? {
        val parts = text.split('.')
        val digits = parts.all { part -> part.isNotEmpty() && part.all { it in '0'..'9' } }
        val shape = parts.size <= 2 && parts[0].length <= MAX_INT_DIGITS && (parts.getOrNull(1)?.length ?: 0) <= MAX_FRACTION_DIGITS
        val value = if (digits && shape) BigDecimal(text) else return null
        return value.takeIf { it.signum() > 0 && it.stripTrailingZeros().scale() <= maxScale }
    }
}
