package com.pirlruc.medsilo.domain.lab.parse

import com.pirlruc.medsilo.domain.lab.AnalyteCatalogue
import com.pirlruc.medsilo.domain.lab.AnalyteGroup
import com.pirlruc.medsilo.domain.lab.NameNormalizer
import java.time.LocalDate
import java.time.YearMonth

/**
 * Turns recognised report text into candidate rows for the review step. Pure, total and bounded (APP-PARSE-001):
 * input beyond [ParserLimits] is dropped and reported as `truncated`, nothing recurses, nothing is logged. It never
 * looks for a patient name, birth date or identifier.
 */
object LabReportParser {
    /** Parses [doc]. [today] bounds the report date; [catalogue] and [limits] default to the shipped values. */
    fun parse(
        doc: OcrDocument,
        today: LocalDate,
        catalogue: AnalyteCatalogue = AnalyteCatalogue.default,
        limits: ParserLimits = ParserLimits(),
    ): ParsedReport = ReportScan(RowParser(catalogue, limits), limits, today).run(doc)
}

private class PageRow(val page: Int, val text: String, val lines: IntRange)

private class ReportScan(private val rowParser: RowParser, private val limits: ParserLimits, private val today: LocalDate) {
    private var truncated = false
    private var unparsed = 0
    private var section: AnalyteGroup? = null
    private val out = ArrayList<ParsedRow>()

    fun run(doc: OcrDocument): ParsedReport {
        val rows = prepare(doc)
        var i = 0
        while (i < rows.size) {
            if (out.size >= limits.maxRows) {
                truncated = true
                break
            }
            i = step(rows, i)
        }
        return ParsedReport(out.toList(), reportDate(rows), labName(rows), unparsed, truncated)
    }

    private fun prepare(doc: OcrDocument): List<PageRow> {
        truncated = doc.pages.size > limits.maxPages
        var budget = limits.maxTotalChars
        val rows = ArrayList<PageRow>()
        for ((p, page) in doc.pages.take(limits.maxPages).withIndex()) {
            truncated = truncated || page.lines.size > limits.maxLinesPerPage
            val clean = ArrayList<CleanLine>()
            for ((i, line) in page.lines.take(limits.maxLinesPerPage).withIndex()) {
                val text = TextSanitizer.clean(line.text, limits.maxLineChars)
                truncated = truncated || line.text.length > limits.maxLineChars
                if (text.length > budget) {
                    truncated = true
                    break
                }
                budget -= text.length
                clean += CleanLine(i, text, line.box)
            }
            RowClusterer.cluster(clean).mapTo(rows) { PageRow(p, it.text, it.sourceLines) }
        }
        return rows
    }

    private fun step(rows: List<PageRow>, i: Int): Int {
        val row = rows[i]
        val key = NameNormalizer.key(row.text)
        val sectionHere = SECTIONS[key]
        if (isHeader(key) || sectionHere != null) {
            section = sectionHere ?: section
            return i + 1
        }
        val single = rowParser.parse(row.text, section)
        val joined = if (wantsContinuation(single, row)) continuation(rows, i) else null
        if (joined != null) {
            out += joined
            return i + 2
        }
        if (single == null) unparsed++ else out += single.copy(page = row.page, sourceLines = row.lines)
        return i + 1
    }

    /** The row made of line [i] and the next line, when the next line starts with a number and a value results. */
    private fun continuation(rows: List<PageRow>, i: Int): ParsedRow? {
        val row = rows[i]
        val next = rows.getOrNull(i + 1)
        if (next == null || next.page != row.page || !continues(next.text)) return null
        val joined = rowParser.parse(row.text + " " + next.text, section)
        if (joined?.value == null) return null
        return joined.copy(
            page = row.page,
            sourceLines = minOf(row.lines.first, next.lines.first)..maxOf(row.lines.last, next.lines.last),
            notes = joined.notes + RowNote.CONTINUED_LINE,
            confidence = if (joined.confidence == Confidence.HIGH) Confidence.MEDIUM else joined.confidence,
        )
    }

    private fun isHeader(key: String): Boolean = "resultado" in key && ("unidade" in key || "referencia" in key)

    /** A name-only row (two letters, no number) may continue on the next row. */
    private fun wantsContinuation(single: ParsedRow?, row: PageRow): Boolean {
        val open = single == null || RowNote.UNREADABLE_VALUE in single.notes
        val nameOnly = row.text.count { it.isLetter() } >= 2 && row.text.split(' ').none { DecimalParser.parse(it) != null }
        return open && nameOnly
    }

    private fun continues(text: String): Boolean {
        val c = text[0]
        return c in '0'..'9' || c == '<' || c == '>'
    }

    private fun reportDate(rows: List<PageRow>): LocalDate? {
        for (words in listOf(COLLECTION_WORDS, FALLBACK_WORDS)) {
            for (row in rows) {
                val tokens = NameNormalizer.key(row.text).split(' ').toSet()
                val eligible = words.any { it in tokens } && "nascimento" !in tokens && "validade" !in tokens
                val date = if (eligible) dateIn(row.text) else null
                if (date != null) return date
            }
        }
        return null
    }

    private fun dateIn(text: String): LocalDate? {
        val iso = ISO_DATE.findAll(text).map { Triple(it.groupValues[1], it.groupValues[2], it.groupValues[3]) }
        val dmy = DMY_DATE.findAll(text).map { Triple(it.groupValues[3], it.groupValues[2], it.groupValues[1]) }
        return (iso + dmy).mapNotNull { (y, m, d) -> validDate(y.toInt(), m.toInt(), d.toInt()) }.firstOrNull()
    }

    private fun validDate(year: Int, month: Int, day: Int): LocalDate? {
        if (year !in EARLIEST.year..today.year || month !in 1..12) return null
        if (day !in 1..YearMonth.of(year, month).lengthOfMonth()) return null
        return LocalDate.of(year, month, day).takeIf { it <= today }
    }

    private fun labName(rows: List<PageRow>): String? = rows.filter { it.page == 0 }
        .take(LAB_SCAN_ROWS)
        .firstOrNull { row -> NameNormalizer.key(row.text).let { key -> LAB_WORDS.any { it in key } } }
        ?.text
        ?.take(MAX_LAB_NAME)

    private companion object {
        const val LAB_SCAN_ROWS = 8
        const val MAX_LAB_NAME = 80
        val EARLIEST: LocalDate = LocalDate.of(1990, 1, 1)
        val COLLECTION_WORDS = setOf("colheita", "recolha")
        val FALLBACK_WORDS = setOf("emissao", "data")
        val LAB_WORDS = listOf("laborat", "analises clinicas", "clinica", "hospital", "diagnostic")
        val DMY_DATE = Regex("(?<!\\d)(\\d{1,2})[/.-](\\d{1,2})[/.-](\\d{4})(?!\\d)")
        val ISO_DATE = Regex("(?<!\\d)(\\d{4})-(\\d{2})-(\\d{2})(?!\\d)")
        val SECTIONS =
            mapOf(
                "hemograma" to AnalyteGroup.HEMATOLOGY,
                "hemograma completo" to AnalyteGroup.HEMATOLOGY,
                "hematologia" to AnalyteGroup.HEMATOLOGY,
                "serie branca" to AnalyteGroup.HEMATOLOGY,
                "serie vermelha" to AnalyteGroup.HEMATOLOGY,
                "urina tipo ii" to AnalyteGroup.URINE,
                "urina ii" to AnalyteGroup.URINE,
                "urina tipo 2" to AnalyteGroup.URINE,
                "urina" to AnalyteGroup.URINE,
                "analise sumaria de urina" to AnalyteGroup.URINE,
                "perfil lipidico" to AnalyteGroup.LIPIDS,
                "funcao tiroideia" to AnalyteGroup.THYROID,
                "hormonas" to AnalyteGroup.THYROID,
                "bioquimica" to AnalyteGroup.OTHER,
                "bioquimica sangue" to AnalyteGroup.OTHER,
            )
    }
}
