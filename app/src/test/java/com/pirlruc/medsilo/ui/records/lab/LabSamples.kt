package com.pirlruc.medsilo.ui.records.lab

import com.pirlruc.medsilo.domain.lab.Comparator
import com.pirlruc.medsilo.domain.lab.LabResult
import com.pirlruc.medsilo.domain.lab.ReferenceRange
import com.pirlruc.medsilo.domain.lab.parse.Confidence
import com.pirlruc.medsilo.domain.lab.parse.ParsedReport
import com.pirlruc.medsilo.domain.lab.parse.ParsedRow
import com.pirlruc.medsilo.domain.lab.parse.RowNote
import java.math.BigDecimal
import java.time.LocalDate

/** Synthetic lab rows only. Nothing here comes from a real report. */
internal object LabSamples {
    fun range(low: String?, high: String?, lowOpen: Boolean = false, highOpen: Boolean = false) = ReferenceRange(low?.let(::BigDecimal), high?.let(::BigDecimal), lowOpen, highOpen, "${low.orEmpty()} - ${high.orEmpty()}")

    fun parsed(
        name: String = "Glicose",
        analyteId: String? = "glucose",
        value: String? = "92",
        unit: String? = "mg/dL",
        reference: ReferenceRange? = range("70", "99"),
        confidence: Confidence = Confidence.HIGH,
        notes: Set<RowNote> = emptySet(),
        candidates: List<String> = emptyList(),
        comparator: Comparator = Comparator.NONE,
    ) = ParsedRow(
        analyteId, candidates, name, comparator, value?.let(::BigDecimal), value ?: "9?", unit ?: "mg/dl", unit, reference,
        reference?.printed.orEmpty(), 0, 0..0, confidence, notes,
    )

    fun report(
        rows: List<ParsedRow> = listOf(parsed()),
        date: LocalDate? = LocalDate.of(2026, 1, 15),
        lab: String? = "Synthetic Lab",
        truncated: Boolean = false,
    ) = ParsedReport(rows, date, lab, unparsedLines = 0, truncated = truncated)

    /** Three proposals: a sure one, a low-confidence one, and an unmatched one. */
    val mixed: ParsedReport = report(
        listOf(
            parsed(),
            parsed("Hemoglobina", "hemoglobin", "13.5", "g/dL", range("12.0", "16.0"), Confidence.LOW, setOf(RowNote.OCR_DIGIT_REPAIRED)),
            parsed("Synthetic marker", null, "4.2", null, range(null, "5", highOpen = true), Confidence.MEDIUM, setOf(RowNote.UNMATCHED_NAME, RowNote.UNKNOWN_UNIT)),
        ),
    )

    fun stored(
        index: Int,
        analyteId: String? = "glucose",
        name: String = "Glicose",
        value: String = "92",
        unit: String = "mg/dL",
        reference: ReferenceRange? = range("70", "99"),
        comparator: Comparator = Comparator.NONE,
        attachmentId: String? = "a1",
        recordId: String = "r1",
    ) = LabResult("l$index", recordId, attachmentId, index, analyteId, name, comparator, BigDecimal(value), unit, reference)
}
