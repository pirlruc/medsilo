package com.pirlruc.medsilo.domain.lab

import com.pirlruc.medsilo.domain.lab.parse.OcrDocument
import com.pirlruc.medsilo.domain.lab.parse.ParsedReport
import com.pirlruc.medsilo.domain.lab.parse.ParserLimits

/** The output bounds of APP-PARSE-001, shared by the property tests and the fuzz targets. */
internal object ParseInvariants {
    fun check(
        doc: OcrDocument,
        report: ParsedReport,
        limits: ParserLimits = ParserLimits(),
    ) {
        check(report.rows.size <= limits.maxRows) { "too many rows" }
        for (row in report.rows) {
            check(row.page in doc.pages.indices) { "page out of range" }
            val lines = doc.pages[row.page].lines.size
            check(row.sourceLines.first >= 0 && row.sourceLines.last < lines && !row.sourceLines.isEmpty()) { "source lines outside the page" }
            val value = row.value
            if (value != null) {
                check(value.scale() <= 9) { "more than 9 fraction digits" }
                check(value.precision() - value.scale() <= 15) { "more than 15 integer digits" }
            }
            check(row.rawName.length <= 80 && row.unitPrinted.length <= 24 && row.rawValue.length <= 40) { "field too long" }
            check(row.referenceText.length <= 60) { "reference text too long" }
        }
        check(report.labName == null || report.labName.length <= 80) { "lab name too long" }
        check(report.unparsedLines >= 0) { "negative count" }
    }
}
