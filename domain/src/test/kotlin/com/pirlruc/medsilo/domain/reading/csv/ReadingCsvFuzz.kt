package com.pirlruc.medsilo.domain.reading.csv

import com.pirlruc.medsilo.domain.reading.GlucoseUnit
import java.math.BigDecimal

/**
 * Jazzer entry for exported CSV text, which is hostile by default (APP-PARSE-001). The first byte picks the hints; the
 * rest is UTF-8 with invalid bytes replaced. Whatever the bytes, parsing may not throw, may not exceed its limits, must
 * not break the count invariants, and must finish quickly.
 */
class ReadingCsvFuzz {
    companion object {
        private const val BOUND_NANOS = 10_000_000_000L
        private const val MAX_SCALE = 3

        @JvmStatic
        fun fuzzerTestOneInput(data: ByteArray) {
            val flags = data.firstOrNull()?.toInt() ?: 0
            val text = String(data, minOf(1, data.size), maxOf(0, data.size - 1), Charsets.UTF_8)
            val hints = hints(flags)
            val started = System.nanoTime()
            val result = ReadingCsvParser.parse(text, hints)
            if (result is CsvParseResult.Parsed) verify(result, text)
            check(System.nanoTime() - started < BOUND_NANOS) { "parse took too long" }
        }

        /** The hints a flag byte stands for: unit from bits 0-1, date order from bits 2-3. */
        internal fun hints(flags: Int): CsvHints = CsvHints(
            when (flags and 3) {
                1 -> GlucoseUnit.MG_DL
                2 -> GlucoseUnit.MMOL_L
                else -> null
            },
            when ((flags shr 2) and 3) {
                1 -> DateOrder.DAY_FIRST
                2 -> DateOrder.MONTH_FIRST
                else -> null
            },
        )

        private fun verify(
            parsed: CsvParseResult.Parsed,
            text: String,
        ) {
            check(parsed.rows.size <= CsvLimits.MAX_READINGS) { "over the reading cap" }
            check(parsed.skipped.size <= CsvLimits.MAX_SKIP_DETAIL && parsed.skipped.size <= parsed.skippedTotal) { "skip detail out of bounds" }
            check(parsed.rows.size + parsed.skippedTotal <= text.count { it == '\n' || it == '\r' } + 1) { "more rows than lines" }
            if (parsed.needs.isNotEmpty()) check(parsed.rows.isEmpty() && parsed.skippedTotal == 0) { "rows despite needs" }
            for (row in parsed.rows) {
                val number = BigDecimal(row.value)
                check(number.signum() > 0 && number.scale() <= MAX_SCALE && row.value.length <= 20) { "bad value ${row.value.length}" }
                check(row.line >= 1 && row.local.year in 1990..2100) { "row out of bounds" }
                check(row.sourceKeyBase.length <= 160) { "key too long" }
            }
        }
    }
}
