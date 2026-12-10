package com.pirlruc.medsilo.domain.lab

import com.pirlruc.medsilo.domain.lab.parse.LabReportParser
import com.pirlruc.medsilo.domain.lab.parse.ParserLimits
import java.time.LocalDate

/**
 * Jazzer entry for recognised report text, which comes from a camera and is hostile by default (APP-PARSE-001). Whatever
 * the bytes, parsing may not throw, may not exceed its limits, and must finish quickly.
 */
class LabReportFuzz {
    companion object {
        private const val BOUND_NANOS = 10_000_000_000L
        private val today = LocalDate.of(2026, 12, 10)

        @JvmStatic
        fun fuzzerTestOneInput(data: ByteArray) {
            val doc = FuzzDocument.decode(data)
            val started = System.nanoTime()
            val report = LabReportParser.parse(doc, today)
            ParseInvariants.check(doc, report)
            check(OcrText.join(doc).length <= ParserLimits().maxTotalChars) { "search text over its cap" }
            for (row in report.rows) {
                val value = row.value ?: continue
                LabFlag.of(value, row.comparator, row.reference)
            }
            check(System.nanoTime() - started < BOUND_NANOS) { "parse took too long" }
        }
    }
}
