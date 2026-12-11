package com.pirlruc.medsilo.domain.reading.csv

/** Hard caps on a CSV import (APP-PARSE-001). Over any of them the file is [CsvParseResult.TooLarge], never partly read. */
object CsvLimits {
    /** Largest text accepted, in characters; the caller reads one unit over to detect it. */
    const val MAX_CHARS: Int = 8 * 1024 * 1024

    /** Most non-blank records (header and title rows included). */
    const val MAX_RECORDS: Int = 60_000

    /** Most readings one file may yield; equals the validator's import cap. */
    const val MAX_READINGS: Int = 50_000

    /** Most cells in one record. */
    const val MAX_COLUMNS: Int = 64

    /** Most characters in one cell. */
    const val MAX_CELL_CHARS: Int = 512

    /** The header must be among this many first non-blank records. */
    const val HEADER_SEARCH: Int = 10

    /** Skipped rows kept with their line number; the rest are only counted. */
    const val MAX_SKIP_DETAIL: Int = 100
}
