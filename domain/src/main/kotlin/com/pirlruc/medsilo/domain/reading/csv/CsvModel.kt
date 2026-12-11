package com.pirlruc.medsilo.domain.reading.csv

import com.pirlruc.medsilo.domain.reading.GlucoseContext
import com.pirlruc.medsilo.domain.reading.GlucoseUnit
import java.time.LocalDateTime

/** The export dialect a file was recognised as. */
enum class CsvFormat {
    /** LibreView / FreeStyle Libre "Glucose Data": `Device Timestamp`, `Record Type`, per-type glucose columns. */
    LIBREVIEW,

    /** A meter or app export with a timestamp (or date plus time) column and a glucose column. */
    GENERIC_GLUCOSE,
}

/** How the numeric parts of a non-ISO date are ordered. Never inferred from locale. */
enum class DateOrder {
    /** `31/12/2026`. */
    DAY_FIRST,

    /** `12/31/2026`. */
    MONTH_FIRST,
}

/** A choice the file cannot make for itself; the preview asks and the caller parses again with [CsvHints]. */
enum class CsvNeed {
    /** No glucose unit in a header or a unit column. */
    UNIT,

    /** Non-ISO dates with no value that proves the order. */
    DATE_ORDER,
}

/** Why one data line did not become a reading. */
enum class SkipReason {
    /** The glucose cell is empty. */
    NO_VALUE,

    /** The meter printed `HI` or `LO`. Counted, not turned into a comparator. */
    OUT_OF_METER_RANGE,

    /** The glucose cell is not a positive plain decimal. */
    BAD_NUMBER,

    /** A token such as `6.500` that could be a decimal or a thousands group. */
    AMBIGUOUS_NUMBER,

    /** The timestamp is malformed, two-digit year, unsupported clock, impossible, or contradicts the date order. */
    BAD_DATE,

    /** The value is outside what a glucose meter can report. */
    IMPLAUSIBLE,

    /** A LibreView record type other than historic, scan or strip. */
    RECORD_TYPE_IGNORED,

    /** The line ends before a column that is needed. */
    SHORT_ROW,

    /** The unit cell is not mg/dL or mmol/L. */
    BAD_UNIT,
}

/** Fixed reasons a file is not read at all; never file text. */
enum class UnrecognisedReason {
    /** Nothing but blank lines. */
    EMPTY,

    /** No header with a timestamp and a glucose column in the first non-blank lines. */
    NO_HEADER,

    /** The glucose columns carry both mg/dL and mmol/L. */
    UNIT_CONFLICT,
}

/** The person's answers to [CsvNeed]; each is used only where the file itself does not say. */
data class CsvHints(val unit: GlucoseUnit? = null, val dateOrder: DateOrder? = null)

/** A skipped data line: its physical line number and why. */
data class CsvSkip(val line: Int, val reason: SkipReason)

/**
 * One glucose reading as read from a file, before a zone is applied. [value] is a plain decimal with `.` as mark,
 * [sourceKeyBase] is the dedup key and never contains a zone.
 */
data class ParsedCsvReading(
    val line: Int,
    val local: LocalDateTime,
    val value: String,
    val unit: GlucoseUnit,
    val context: GlucoseContext,
    val sourceKeyBase: String,
)

/** The outcome of [ReadingCsvParser.parse]. */
sealed interface CsvParseResult {
    /**
     * A recognised file. When [needs] is not empty, [rows] and [skipped] are empty and [skippedTotal] is 0: ask, then parse
     * again with [CsvHints]. Otherwise `rows.size + skippedTotal` is the number of data lines.
     */
    data class Parsed(
        val format: CsvFormat,
        val rows: List<ParsedCsvReading>,
        val skipped: List<CsvSkip>,
        val skippedTotal: Int,
        val needs: Set<CsvNeed>,
        val unit: GlucoseUnit?,
        val dateOrder: DateOrder?,
    ) : CsvParseResult

    /** Not a glucose export this parser reads. */
    data class Unrecognised(val reason: UnrecognisedReason) : CsvParseResult

    /** A limit in [CsvLimits] was exceeded; nothing is imported. */
    data object TooLarge : CsvParseResult
}
