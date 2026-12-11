package com.pirlruc.medsilo.domain.lab.parse

import com.pirlruc.medsilo.domain.lab.Comparator
import com.pirlruc.medsilo.domain.lab.ReferenceRange
import java.math.BigDecimal
import java.time.LocalDate

/** How sure the parser is of a row. The review step shows the lower ones first. */
enum class Confidence { HIGH, MEDIUM, LOW }

/** Why a row is less certain than it could be. */
enum class RowNote {
    AMBIGUOUS_NAME,
    UNMATCHED_NAME,
    UNKNOWN_UNIT,
    UNIT_ASSUMED,
    AMBIGUOUS_SEPARATOR,
    OCR_DIGIT_REPAIRED,
    AMBIGUOUS_REFERENCE,
    IMPLAUSIBLE_VALUE,
    UNREADABLE_VALUE,
    CONTINUED_LINE,
}

/**
 * One row read from a report. [analyteId] is null when the name matched nothing or was ambiguous (then [candidates]
 * may offer ids). [unit] is the catalogue symbol when the printed unit is a known unit of the analyte.
 * [sourceLines] index the page's input line list. [referenceText] is the printed reference, for display only; it is
 * never used for a flag unless it was read as [reference].
 */
data class ParsedRow(
    val analyteId: String?,
    val candidates: List<String>,
    val rawName: String,
    val comparator: Comparator,
    val value: BigDecimal?,
    val rawValue: String,
    val unitPrinted: String,
    val unit: String?,
    val reference: ReferenceRange?,
    val referenceText: String,
    val page: Int,
    val sourceLines: IntRange,
    val confidence: Confidence,
    val notes: Set<RowNote>,
)

/** Everything read from one document. [truncated] is true when a limit dropped input. */
data class ParsedReport(
    val rows: List<ParsedRow>,
    val reportDate: LocalDate?,
    val labName: String?,
    val unparsedLines: Int,
    val truncated: Boolean,
)
