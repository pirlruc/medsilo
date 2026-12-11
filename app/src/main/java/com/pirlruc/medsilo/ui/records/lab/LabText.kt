package com.pirlruc.medsilo.ui.records.lab

import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.data.ocr.ScanFailure
import com.pirlruc.medsilo.domain.lab.Analyte
import com.pirlruc.medsilo.domain.lab.AnalyteCatalogue
import com.pirlruc.medsilo.domain.lab.AnalyteGroup
import com.pirlruc.medsilo.domain.lab.Comparator
import com.pirlruc.medsilo.domain.lab.LabFlag
import com.pirlruc.medsilo.domain.lab.LabIssue
import com.pirlruc.medsilo.domain.lab.LabResult
import com.pirlruc.medsilo.domain.lab.LabResultValidator
import com.pirlruc.medsilo.domain.lab.NameNormalizer
import com.pirlruc.medsilo.domain.lab.ReferenceRange
import com.pirlruc.medsilo.domain.lab.parse.ParserLimits
import com.pirlruc.medsilo.domain.lab.parse.RowNote
import com.pirlruc.medsilo.ui.records.TextRes
import java.math.BigDecimal
import java.text.DecimalFormatSymbols
import java.util.Locale

/**
 * Maps lab enums to string resources and formats stored values (APP-I18N-001). Pure, so every entry is tested.
 * Nothing here interprets a result: a flag only repeats the lab's own printed range (Q12).
 */
object LabText {
    fun failure(reason: ScanFailure): Int = when (reason) {
        ScanFailure.LOCKED -> R.string.lab_failed_locked
        ScanFailure.UNREADABLE -> R.string.lab_failed_unreadable
        ScanFailure.TOO_LARGE -> R.string.lab_failed_too_large
        ScanFailure.RECOGNIZER_ERROR -> R.string.lab_failed_recognizer
        ScanFailure.TIMEOUT -> R.string.lab_failed_timeout
    }

    fun message(message: LabMessage): Int = when (message) {
        LabMessage.NO_RECORD -> R.string.lab_save_no_record
        LabMessage.ATTACHMENT_GONE -> R.string.lab_save_attachment_gone
        LabMessage.LOCKED -> R.string.lab_save_locked
        LabMessage.SAVE_FAILED -> R.string.lab_save_failed
    }

    fun issue(issue: LabIssue): TextRes = when (issue) {
        LabIssue.NAME_BLANK -> TextRes(R.string.lab_issue_name_blank)
        LabIssue.NAME_TOO_LONG -> TextRes(R.string.lab_issue_name_too_long, LabResultValidator.MAX_NAME)
        LabIssue.VALUE_INVALID -> TextRes(R.string.lab_issue_value_invalid)
        LabIssue.UNIT_TOO_LONG -> TextRes(R.string.lab_issue_unit_too_long, LabResultValidator.MAX_UNIT)
        LabIssue.RANGE_INVERTED -> TextRes(R.string.lab_issue_range_inverted)
        LabIssue.RANGE_INVALID -> TextRes(R.string.lab_issue_range_invalid)
        LabIssue.ANALYTE_UNKNOWN -> TextRes(R.string.lab_issue_analyte_unknown)
        LabIssue.TOO_MANY_ROWS -> TextRes(R.string.lab_issue_too_many_rows, LabResultValidator.MAX_ROWS)
    }

    fun note(note: RowNote): Int = when (note) {
        RowNote.AMBIGUOUS_NAME -> R.string.lab_note_ambiguous_name
        RowNote.UNMATCHED_NAME -> R.string.lab_note_unmatched_name
        RowNote.UNKNOWN_UNIT -> R.string.lab_note_unknown_unit
        RowNote.UNIT_ASSUMED -> R.string.lab_note_unit_assumed
        RowNote.AMBIGUOUS_REFERENCE -> R.string.lab_note_check_range
        RowNote.CONTINUED_LINE -> R.string.lab_note_continued
        RowNote.AMBIGUOUS_SEPARATOR, RowNote.OCR_DIGIT_REPAIRED, RowNote.IMPLAUSIBLE_VALUE, RowNote.UNREADABLE_VALUE ->
            R.string.lab_note_check_value
    }

    /** The distinct note labels of a row, in a stable order. */
    fun notes(notes: Set<RowNote>): List<Int> = RowNote.entries.filter { it in notes }.map(::note).distinct()

    fun flag(flag: LabFlag): Int = when (flag) {
        LabFlag.BELOW_PRINTED_RANGE -> R.string.lab_flag_below
        LabFlag.ABOVE_PRINTED_RANGE -> R.string.lab_flag_above
        LabFlag.WITHIN_PRINTED_RANGE -> R.string.lab_flag_within
    }

    fun group(group: AnalyteGroup): Int = GROUPS.getValue(group)

    private val GROUPS: Map<AnalyteGroup, Int> = mapOf(
        AnalyteGroup.HEMATOLOGY to R.string.lab_group_hematology,
        AnalyteGroup.GLUCOSE to R.string.lab_group_glucose,
        AnalyteGroup.LIPIDS to R.string.lab_group_lipids,
        AnalyteGroup.RENAL to R.string.lab_group_renal,
        AnalyteGroup.LIVER to R.string.lab_group_liver,
        AnalyteGroup.IONS to R.string.lab_group_ions,
        AnalyteGroup.THYROID to R.string.lab_group_thyroid,
        AnalyteGroup.VITAMINS_IRON to R.string.lab_group_vitamins_iron,
        AnalyteGroup.INFLAMMATION to R.string.lab_group_inflammation,
        AnalyteGroup.URINE to R.string.lab_group_urine,
        AnalyteGroup.OTHER to R.string.lab_group_other,
    )

    /** How a comparator is shown; [Comparator.NONE] is "=". */
    fun comparator(comparator: Comparator): String = when (comparator) {
        Comparator.NONE -> "="
        Comparator.LT -> "<"
        Comparator.LE -> "≤"
        Comparator.GT -> ">"
        Comparator.GE -> "≥"
    }

    /** Pages a file may have before only the first ones are read. */
    val maxPages: Int get() = ParserLimits().maxPages

    /** The catalogue name of [analyte] in [locale]: Portuguese for `pt`, English otherwise. */
    fun name(analyte: Analyte, locale: Locale): String = if (locale.language == "pt") analyte.namePt else analyte.nameEn

    /** The name a stored row is shown under: its catalogue test, else the name as printed. */
    fun name(result: LabResult, locale: Locale, catalogue: AnalyteCatalogue = AnalyteCatalogue.default): String =
        result.analyteId?.let(catalogue::byId)?.let { name(it, locale) } ?: result.rawName

    /** [value] as plain digits with the decimal separator of [locale]. */
    fun number(value: BigDecimal, locale: Locale): String =
        value.toPlainString().replace('.', DecimalFormatSymbols.getInstance(locale).decimalSeparator)

    /** Comparator, value, and unit, such as "< 0.5 mg/dL". */
    fun value(result: LabResult, locale: Locale): String {
        val prefix = if (result.comparator == Comparator.NONE) "" else comparator(result.comparator) + " "
        return listOf(prefix + number(result.value, locale), result.unit).filter { it.isNotBlank() }.joinToString(" ")
    }

    /** The printed range from its bounds: "70 – 99", "< 200", "≥ 5". Null when there is no bound. */
    fun range(reference: ReferenceRange?, locale: Locale): String? {
        val low = reference?.low
        val high = reference?.high
        return when {
            low != null && high != null -> "${number(low, locale)} – ${number(high, locale)}"
            high != null -> "${comparator(if (reference.highOpen) Comparator.LT else Comparator.LE)} ${number(high, locale)}"
            low != null -> "${comparator(if (reference.lowOpen) Comparator.GT else Comparator.GE)} ${number(low, locale)}"
            else -> null
        }
    }

    /**
     * Catalogue tests whose name or alias contains [query] after folding case and accents, with the parser's
     * [candidates] first. This is the person searching a list, not automatic matching.
     */
    fun search(query: String, candidates: List<String>, catalogue: AnalyteCatalogue = AnalyteCatalogue.default): List<Analyte> {
        val key = NameNormalizer.key(query)
        val hits = catalogue.analytes.filter { analyte ->
            key.isEmpty() || (listOf(analyte.namePt, analyte.nameEn) + analyte.aliases).any { NameNormalizer.key(it).contains(key) }
        }
        val first = candidates.mapNotNull(catalogue::byId).filter { it in hits }
        return first + (hits - first.toSet())
    }

    /** The unit symbols of the row's catalogue test, or none for a row without one. */
    fun units(analyteId: String?, catalogue: AnalyteCatalogue = AnalyteCatalogue.default): List<String> =
        analyteId?.let(catalogue::byId)?.units?.map { it.symbol }.orEmpty()
}
