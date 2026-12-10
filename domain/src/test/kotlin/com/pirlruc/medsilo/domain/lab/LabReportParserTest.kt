package com.pirlruc.medsilo.domain.lab

import com.pirlruc.medsilo.domain.lab.LabFixtures.row
import com.pirlruc.medsilo.domain.lab.parse.Confidence
import com.pirlruc.medsilo.domain.lab.parse.LabReportParser
import com.pirlruc.medsilo.domain.lab.parse.OcrBox
import com.pirlruc.medsilo.domain.lab.parse.OcrDocument
import com.pirlruc.medsilo.domain.lab.parse.OcrLine
import com.pirlruc.medsilo.domain.lab.parse.OcrPage
import com.pirlruc.medsilo.domain.lab.parse.ParsedReport
import com.pirlruc.medsilo.domain.lab.parse.ParserLimits
import com.pirlruc.medsilo.domain.lab.parse.RowNote
import java.math.BigDecimal
import java.time.LocalDate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LabReportParserTest {
    private fun lines(vararg text: String): ParsedReport = LabFixtures.parse(LabFixtures.doc(text.toList()))

    private fun bd(text: String) = BigDecimal(text)

    @Test
    fun hemogramaFixture() {
        val report = LabFixtures.parse("report-hemograma.txt")
        assertEquals(LocalDate.of(2024, 3, 12), report.reportDate)
        assertEquals("Laboratorio Exemplo Sintetico", report.labName)
        assertEquals(13, report.rows.size)
        assertEquals(4, report.unparsedLines)
        assertFalse(report.truncated)
        val hb = report.row("hemoglobin")
        assertEquals(bd("14.2"), hb.value)
        assertEquals("g/dL", hb.unit)
        assertEquals(bd("12.0"), hb.reference?.low)
        assertEquals(bd("16.0"), hb.reference?.high)
        assertEquals(Confidence.HIGH, hb.confidence)
        assertEquals(emptySet<RowNote>(), hb.notes)
        assertEquals(bd("6.50"), report.row("wbc").value)
        assertEquals("x10^3/µL", report.row("wbc").unit)
        assertEquals("x10^12/L", report.row("rbc").unit)
        assertEquals(bd("62.1"), report.row("neutrophils_pct").value)
        assertEquals(bd("4.04"), report.row("neutrophils_abs").value)
        assertEquals("x10^3/µL", report.row("neutrophils_abs").unit)
        val plt = report.row("platelets")
        assertEquals(bd("250000"), plt.value)
        assertEquals("/µL", plt.unit)
        assertEquals(bd("150000"), plt.reference?.low)
        assertEquals(bd("400000"), plt.reference?.high)
        assertEquals(setOf(RowNote.AMBIGUOUS_SEPARATOR), plt.notes)
        assertEquals(Confidence.LOW, plt.confidence)
        for (id in listOf("hematocrit", "mcv", "mch", "mchc", "rdw", "lymphocytes_pct", "mpv")) assertEquals(Confidence.HIGH, report.row(id).confidence, id)
    }

    @Test
    fun bioquimicaFixture() {
        val report = LabFixtures.parse("report-bioquimica.txt")
        assertEquals(LocalDate.of(2024, 3, 14), report.reportDate)
        assertEquals("Hospital Sintetico de Exemplo", report.labName)
        assertEquals(11, report.rows.size)
        assertEquals(2, report.unparsedLines)
        val glucose = report.row("glucose")
        assertEquals(bd("95"), glucose.value)
        assertEquals("Glicose (soro)", glucose.rawName)
        assertEquals(Confidence.HIGH, glucose.confidence)
        assertEquals(bd("5.7"), report.row("hba1c", 0).value)
        assertEquals("%", report.row("hba1c", 0).unit)
        assertEquals(bd("39"), report.row("hba1c", 1).value)
        assertEquals("mmol/mol", report.row("hba1c", 1).unit)
        assertEquals(bd("0.92"), report.row("creatinine").value)
        assertEquals(bd("15"), report.row("urea").reference?.low)
        assertEquals(bd("45"), report.row("urea").reference?.high)
        val ast = report.row("ast")
        assertEquals(bd("40"), ast.reference?.high)
        assertTrue(ast.reference!!.highOpen)
        assertFalse(report.row("alt").reference!!.highOpen)
        assertEquals(bd("3.5"), report.row("potassium").reference?.low)
        assertEquals(bd("140"), report.row("sodium").value)
        assertEquals(bd("102"), report.row("chloride").value)
        assertEquals(bd("9.4"), report.row("calcium").value)
    }

    @Test
    fun lipidosFixtureKeepsMultiRangeBlocksOutOfFlags() {
        val report = LabFixtures.parse("report-lipidos.txt")
        assertEquals(4, report.rows.size)
        val total = report.row("cholesterol_total")
        assertNull(total.reference)
        assertTrue(RowNote.AMBIGUOUS_REFERENCE in total.notes)
        assertEquals("< 200 200-239 > 240", total.referenceText)
        assertEquals(bd("210"), total.value)
        assertNull(report.row("cholesterol_hdl").reference)
        assertEquals(bd("130"), report.row("cholesterol_ldl").reference?.high)
        assertEquals(bd("150"), report.row("triglycerides").value)
    }

    @Test
    fun tiroideVitaminasFixture() {
        val report = LabFixtures.parse("report-tiroide-vitaminas.txt")
        assertEquals(6, report.rows.size)
        val tsh = report.row("tsh")
        assertEquals(bd("2.10"), tsh.value)
        assertEquals("mUI/L", tsh.unit)
        assertEquals(Confidence.HIGH, tsh.confidence)
        assertEquals(bd("1.15"), report.row("ft4").value)
        val d = report.row("vitamin_d_25oh")
        assertEquals(bd("28.4"), d.value)
        assertEquals(LabFlag.BELOW_PRINTED_RANGE, LabFlag.of(d.value!!, d.comparator, d.reference))
        assertEquals(bd("410"), report.row("vitamin_b12").value)
        assertEquals(bd("85"), report.row("ferritin").value)
        assertEquals(bd("7.2"), report.row("folate").value)
    }

    @Test
    fun urinaFixtureUsesTheSectionToPickBloodOrUrine() {
        val report = LabFixtures.parse("report-urina.txt")
        assertEquals(5, report.rows.size)
        assertEquals(2, report.unparsedLines)
        assertEquals(bd("7.10"), report.row("wbc").value)
        val ph = report.row("urine_ph")
        assertEquals(bd("5.5"), ph.value)
        assertEquals("", ph.unit)
        assertEquals(Confidence.HIGH, ph.confidence)
        assertEquals(bd("1.015"), report.row("urine_density").value)
        assertEquals(bd("25"), report.row("urine_leukocytes").value)
        assertEquals("/µL", report.row("urine_leukocytes").unit)
        assertEquals(bd("3"), report.row("urine_erythrocytes").value)
        assertTrue(report.rows.none { it.rawName.startsWith("Nitritos") || it.rawName.startsWith("Prote") })
    }

    @Test
    fun noisyFixtureFlagsEveryRepair() {
        val report = LabFixtures.parse("report-noisy.txt")
        assertEquals(7, report.rows.size)
        assertEquals(1, report.unparsedLines)
        val glucose = report.row("glucose")
        assertEquals(bd("105"), glucose.value)
        assertEquals("mg/dL", glucose.unit)
        assertEquals("mg/dl", glucose.unitPrinted)
        assertEquals(setOf(RowNote.OCR_DIGIT_REPAIRED), glucose.notes)
        assertEquals(Confidence.LOW, glucose.confidence)
        assertEquals(bd("5.40"), report.row("potassium").value)
        assertEquals(Confidence.HIGH, report.row("creatinine").confidence)
        assertEquals("µg/dL", report.row("iron").unit)
        val assumed = report.row("hemoglobin", 0)
        assertEquals(setOf(RowNote.UNIT_ASSUMED), assumed.notes)
        assertEquals("g/dL", assumed.unit)
        assertEquals("", assumed.unitPrinted)
        val wrapped = report.row("crp")
        assertEquals(bd("4.2"), wrapped.value)
        assertEquals(Confidence.MEDIUM, wrapped.confidence)
        assertEquals(setOf(RowNote.CONTINUED_LINE), wrapped.notes)
        assertEquals(5..6, wrapped.sourceLines)
        val odd = report.row("hemoglobin", 1)
        assertEquals(setOf(RowNote.UNKNOWN_UNIT), odd.notes)
        assertNull(odd.unit)
        assertEquals("mmol/L", odd.unitPrinted)
        assertEquals(bd("12.0"), odd.reference?.low)
    }

    @Test
    fun columnsFixtureRebuildsRowsFromBoxes() {
        val report = LabFixtures.parse(LabFixtures.columns())
        assertEquals(2, report.rows.size)
        val glucose = report.row("glucose")
        assertEquals(bd("95"), glucose.value)
        assertEquals("mg/dL", glucose.unit)
        assertEquals(bd("110"), glucose.reference?.high)
        assertEquals(bd("0.92"), report.row("creatinine").value)
        ParseInvariants.check(LabFixtures.columns(), report)
    }

    @Test
    fun hostileFixtureIsHarmless() {
        val doc = LabFixtures.text("report-hostile.txt")
        val report = LabFixtures.parse(doc)
        ParseInvariants.check(doc, report)
        assertTrue(report.rows.any { it.analyteId == "glucose" && it.value == null && RowNote.UNREADABLE_VALUE in it.notes })
        assertEquals(bd("95"), report.rows.first { it.value == bd("95") }.value)
        assertEquals(bd("140"), report.row("sodium").value)
        assertTrue(RowNote.IMPLAUSIBLE_VALUE in report.row("creatinine").notes)
        assertTrue(report.truncated.not() || report.rows.size <= 300)
    }

    @Test
    fun hugeInputsAreCutAndReported() {
        val oneLine = LabFixtures.doc(listOf("Glicose 95 mg/dL ".repeat(7000)))
        val a = LabFixtures.parse(oneLine)
        assertTrue(a.truncated)
        ParseInvariants.check(oneLine, a)
        val many = LabFixtures.doc(List(10_000) { "Glicose $it mg/dL" })
        val b = LabFixtures.parse(many)
        assertTrue(b.truncated)
        assertEquals(300, b.rows.size)
        ParseInvariants.check(many, b)
        val pages = OcrDocument(List(20) { OcrPage(1, 1, listOf(OcrLine("Glicose 1 mg/dL"))) })
        val c = LabFixtures.parse(pages)
        assertTrue(c.truncated)
        assertEquals(12, c.rows.size)
        val tokens = LabFixtures.parse(LabFixtures.doc(listOf("Glicose 95 mg/dL " + "x ".repeat(500))))
        assertEquals(1, tokens.rows.size)
    }

    @Test
    fun limitsAreHonoured() {
        val doc = LabFixtures.doc(List(5) { "Glicose ${it + 1} mg/dL" })
        fun parse(limits: ParserLimits) = LabReportParser.parse(doc, LabFixtures.TODAY, limits = limits)
        assertEquals(2, parse(ParserLimits(maxRows = 2)).rows.size)
        assertTrue(parse(ParserLimits(maxRows = 2)).truncated)
        assertEquals(3, parse(ParserLimits(maxLinesPerPage = 3)).rows.size)
        assertTrue(parse(ParserLimits(maxLinesPerPage = 3)).truncated)
        assertTrue(parse(ParserLimits(maxLineChars = 10)).truncated)
        assertTrue(parse(ParserLimits(maxTotalChars = 30)).truncated)
        assertEquals(1, parse(ParserLimits(maxTotalChars = 20)).rows.size)
        assertFalse(parse(ParserLimits()).truncated)
        assertTrue(parse(ParserLimits(maxTokensPerRow = 1)).rows.all { it.value == null })
    }

    @Test
    fun comparatorsAndWords() {
        assertEquals(Comparator.LT, lines("Hemoglobina < 5 g/dL").rows.single().comparator)
        assertEquals(Comparator.LT, lines("Hemoglobina <5 g/dL").rows.single().comparator)
        assertEquals(Comparator.LE, lines("Hemoglobina <= 5 g/dL").rows.single().comparator)
        assertEquals(Comparator.GE, lines("Hemoglobina >=5 g/dL").rows.single().comparator)
        assertEquals(Comparator.GT, lines("Hemoglobina > 5").rows.single().comparator)
        assertEquals(Comparator.LT, lines("Hemoglobina inferior a 5 g/dL").rows.single().comparator)
        assertEquals(Comparator.GT, lines("Hemoglobina Superior a 5 g/dL").rows.single().comparator)
        assertEquals(Comparator.LE, lines("Hemoglobina ≤ 5 g/dL").rows.single().comparator)
        assertEquals("<= 5", lines("Hemoglobina ≤ 5 g/dL").rows.single().rawValue)
        assertEquals(Comparator.NONE, lines("Hemoglobina 5 g/dL").rows.single().comparator)
        assertEquals(bd("-2"), lines("Hemoglobina –2 g/dL").rows.single().value)
        assertTrue(lines("Hemoglobina <").rows.single().value == null)
    }

    @Test
    fun spaceThousandsAreJoinedOnlyForCounts() {
        val platelets = lines("Plaquetas 250 000 /µL").rows.single()
        assertEquals(bd("250000"), platelets.value)
        assertEquals("/µL", platelets.unit)
        val wbc = lines("Hemograma", "Leucócitos 6 500 /mm³").rows.single()
        assertEquals("wbc", wbc.analyteId)
        assertEquals(bd("6500"), wbc.value)
        assertEquals(bd("7"), lines("Hemoglobina 7 000 g/dL").rows.single().value)
        assertEquals(bd("7"), lines("Hemoglobina 7 000").rows.single().value)
    }

    @Test
    fun sharedNameWithoutSectionOrUnitStaysAmbiguous() {
        val row = lines("Leucócitos 6 500 /µL").rows.single()
        assertNull(row.analyteId)
        assertEquals(setOf("wbc", "urine_leukocytes"), row.candidates.toSet())
        assertTrue(RowNote.AMBIGUOUS_NAME in row.notes)
        assertEquals(Confidence.LOW, row.confidence)
        assertEquals(bd("6500"), row.value)
        assertEquals(0, lines("Leucócitos").rows.size)
        val byUnit = lines("Leucócitos 6,5 x10^9/L").rows.single()
        assertEquals("wbc", byUnit.analyteId)
        assertTrue(byUnit.candidates.isEmpty())
    }

    @Test
    fun unmatchedNamesNeedAUnitOrAReference() {
        val x = lines("Antigeno XYZ 5,2 ng/mL 0 - 4").rows.single()
        assertNull(x.analyteId)
        assertEquals("Antigeno XYZ", x.rawName)
        assertEquals("ng/mL", x.unitPrinted)
        assertNull(x.unit)
        assertEquals(setOf(RowNote.UNMATCHED_NAME), x.notes)
        assertEquals(Confidence.LOW, x.confidence)
        assertEquals(bd("4"), x.reference?.high)
        assertEquals(1, lines("Foo 5 70 - 110").rows.size)
        assertEquals(1, lines("Foo 12/03 5 mg/dL").rows.size)
        assertEquals(1, lines("Foo -5 mg/dL").rows.size)
        assertEquals(1, lines("Foo +5 %").rows.size)
        assertEquals(1, lines("Foo bar < 5 mmol/L").rows.size)
        assertEquals(1, lines("Foo 5 fL").rows.size)
        for (noise in listOf("Pagina 1 de 3", "Idade 45 anos", "Telefone 210 000 000", "Utente: SINTETICO", "Resultado", "1 2 3", "5", "")) {
            assertEquals(0, lines(noise).rows.size, noise)
        }
    }

    @Test
    fun matchedRowsReportUnitsAndPlausibility() {
        val big = lines("Hemoglobina 135 g/dL").rows.single()
        assertEquals(setOf(RowNote.IMPLAUSIBLE_VALUE), big.notes)
        assertEquals(Confidence.LOW, big.confidence)
        assertEquals(emptySet<RowNote>(), lines("Hemoglobina 135 g/L").rows.single().notes)
        val flag = lines("Hemoglobina 13,5 H 12 - 16").rows.single()
        assertEquals(setOf(RowNote.UNIT_ASSUMED), flag.notes)
        assertEquals(bd("16"), flag.reference?.high)
        assertEquals(setOf(RowNote.UNKNOWN_UNIT), lines("Hemoglobina 13,5 xyz").rows.single().notes)
        assertEquals("g/dL", lines("Hemoglobina 13,5 g / dL").rows.single().unit)
        assertEquals(Confidence.MEDIUM, lines("Glicose soro 95 mg/dL").rows.single().confidence)
        val ambiguousRef = lines("Hemoglobina 13,5 g/dL 12 - 14 - 16").rows.single()
        assertNull(ambiguousRef.reference)
        assertTrue(RowNote.AMBIGUOUS_REFERENCE in ambiguousRef.notes)
        assertEquals("INR", lines("INR 1,1").rows.single().rawName)
        assertEquals("", lines("INR 1,1").rows.single().unit)
        assertEquals(emptySet<RowNote>(), lines("INR 1,1 ratio").rows.single().notes)
    }

    @Test
    fun wrappedNamesJoinOnlyWhenTheNextRowStartsWithANumber() {
        val joined = lines("Glicose", "95 mg/dL 70 - 110").rows.single()
        assertEquals(bd("95"), joined.value)
        assertEquals(setOf(RowNote.CONTINUED_LINE), joined.notes)
        assertEquals(0..1, joined.sourceLines)
        val apart = lines("Glicose", "Observacoes")
        assertEquals(1, apart.rows.size)
        assertNull(apart.rows.single().value)
        assertEquals(RowNote.UNREADABLE_VALUE, apart.rows.single().notes.single())
        val dangling = lines("Glicose", "<")
        assertEquals(2, dangling.rows.size + dangling.unparsedLines)
        assertNull(dangling.rows.single().value)
        assertNull(lines("Observacoes de rotina", "95 mg/dL").rows.single().analyteId)
        val pages =
            OcrDocument(
                listOf(OcrPage(1, 1, listOf(OcrLine("Glicose"))), OcrPage(1, 1, listOf(OcrLine("95 mg/dL")))),
            )
        assertNull(LabFixtures.parse(pages).rows.single().value)
        val moreLetters = lines("Glicose 95 mg/dL", "95 mg/dL")
        assertEquals(1, moreLetters.rows.size)
    }

    @Test
    fun headersAndSectionsAreNotRows() {
        val report = lines("Resultado Unidade Valores de Referencia", "Resultado Referencia", "HEMOGRAMA", "Hemoglobina 13,5 g/dL")
        assertEquals(1, report.rows.size)
        assertEquals(0, report.unparsedLines)
        assertEquals(3, report.rows.single().sourceLines.first)
    }

    @Test
    fun reportDateRules() {
        fun date(vararg text: String) = lines(*text).reportDate
        assertEquals(LocalDate.of(2024, 3, 12), date("Data da colheita 12/03/2024"))
        assertEquals(LocalDate.of(2024, 3, 12), date("Colheita: 12-03-2024 09:30"))
        assertEquals(LocalDate.of(2024, 3, 12), date("Recolha 12.03.2024"))
        assertEquals(LocalDate.of(2024, 3, 12), date("Colheita 2024-03-12"))
        assertEquals(LocalDate.of(2024, 3, 1), date("Colheita 1/3/2024"))
        assertEquals(LocalDate.of(2024, 3, 14), date("Data de emissao 14/03/2024"))
        assertEquals(LocalDate.of(2024, 3, 12), date("Data de emissao 14/03/2024", "Data da colheita 12/03/2024"))
        assertEquals(LocalDate.of(2024, 3, 12), date("Colheita 31/02/2024 12/03/2024"))
        assertNull(date("Colheita 31/02/2024"))
        assertNull(date("Colheita 12/13/2024"))
        assertNull(date("Colheita 12/03/2027"))
        assertNull(date("Colheita 12/03/1989"))
        assertEquals(LocalDate.of(1990, 1, 1), date("Colheita 01/01/1990"))
        assertEquals(LocalDate.of(2026, 12, 10), date("Colheita 10/12/2026"))
        assertNull(date("Colheita 11/12/2026"))
        assertNull(date("Data de nascimento 01/01/1980"))
        assertNull(date("Validade 01/01/2025 data"))
        assertNull(date("Telefone 12/03/2024"))
        assertNull(date("Colheita 112/03/20245"))
        assertNull(date("Colheita sem data"))
    }

    @Test
    fun labNameComesFromTheFirstRowsOnly() {
        assertEquals("Clinica Exemplo", lines("Clinica Exemplo").labName)
        assertEquals("Analises Clinicas SA", lines("x", "Analises Clinicas SA").labName)
        assertEquals(80, lines("Laboratorio " + "L".repeat(200)).labName?.length)
        assertNull(lines("a", "b", "c", "d", "e", "f", "g", "h", "Hospital").labName)
        assertNull(lines("Sem nome").labName)
    }

    @Test
    fun clustererMergesBandsAndKeepsPlainLines() {
        fun l(
            text: String,
            left: Int,
            top: Int,
            right: Int,
            bottom: Int,
        ) = OcrLine(text, OcrBox(left, top, right, bottom))
        val page =
            OcrPage(
                100,
                100,
                listOf(
                    OcrLine("Glicose 95 mg/dL"),
                    l("mg/dL", 50, 20, 60, 30),
                    l("Hemoglobina", 0, 21, 40, 31),
                    l("13,5", 45, 90, 49, 80),
                    l("g/dL", 70, 22, 80, 32),
                    l("flat", 0, 50, 10, 50),
                    l("tall", 20, 0, 30, 100),
                    OcrLine(""),
                    l("", 0, 0, 1, 1),
                ),
            )
        val report = LabFixtures.parse(OcrDocument(listOf(page)))
        assertEquals(2, report.rows.size)
        ParseInvariants.check(OcrDocument(listOf(page)), report)
    }

    @Test
    fun edgeCasesOfTheRowGrammar() {
        assertNull(lines("Hemoglobina inferior 5").rows.single().value)
        assertEquals("Foo -", lines("Foo - 5 mg/dL").rows.single().rawName)
        assertEquals(0, lines("Foo 5 abcd").rows.size)
        assertEquals(0, lines("Foo 5").rows.size)
        assertEquals(bd("1234"), lines("Plaquetas 1234 000 /µL").rows.single().value)
        assertEquals(bd("25"), lines("Plaquetas 25 00 /µL").rows.single().value)
        assertEquals(bd("25"), lines("Plaquetas 25 abc /µL").rows.single().value)
        assertEquals(bd("5"), lines("Glicose", ">5 mg/dL").rows.single().value)
        assertEquals(Comparator.GT, lines("Glicose", ">5 mg/dL").rows.single().comparator)
        assertEquals(Comparator.NONE, lines("Plaquetas 250 000 mg/dL").rows.single().comparator)
        val free = AnalyteCatalogue.of(listOf(Analyte("x_one", AnalyteGroup.OTHER, "Um", "One", emptyList(), "u", listOf(UnitDef("u", emptyList(), SAME)), 1, null)))
        val row = LabReportParser.parse(LabFixtures.doc(listOf("Um 5 u")), LabFixtures.TODAY, free).rows.single()
        assertEquals("x_one", row.analyteId)
        assertEquals(emptySet<RowNote>(), row.notes)
        val unmatched = LabReportParser.parse(LabFixtures.doc(listOf("Um 5")), LabFixtures.TODAY, free).rows.single()
        assertEquals(setOf(RowNote.UNMATCHED_NAME), lines("Foo 5 fL").rows.single().notes)
        assertEquals("x_one", unmatched.analyteId)
    }

    @Test
    fun partlyOverlappingBoxesStayOnSeparateRows() {
        val page = OcrPage(
            10,
            10,
            listOf(
                OcrLine("Glicose 95 mg/dL", OcrBox(0, 0, 10, 100)),
                OcrLine("Sodio 140 mmol/L", OcrBox(0, 90, 10, 190)),
            ),
        )
        assertEquals(2, LabFixtures.parse(OcrDocument(listOf(page))).rows.size)
    }

    @Test
    fun cappedTextNeverEndsInHalfASurrogatePair() {
        val limits = ParserLimits(maxLineChars = 10)
        val doc = OcrDocument(listOf(OcrPage(1, 1, listOf(OcrLine("x".repeat(9) + "\uD83D\uDE00"), OcrLine("x".repeat(9) + "≥"), OcrLine("a≥b")))))
        assertEquals("xxxxxxxxx\nxxxxxxxxx>\na>=b", OcrText.join(doc, limits))
    }

    @Test
    fun clusteringIsIndependentOfInputOrder() {
        val doc = LabFixtures.columns()
        val expected = LabFixtures.parse(doc).rows.map { listOf(it.analyteId, it.value, it.unit, it.reference?.high) }
        val shuffled = doc.pages[0].lines.reversed()
        val again = LabFixtures.parse(OcrDocument(listOf(doc.pages[0].copy(lines = shuffled))))
        assertEquals(expected, again.rows.map { listOf(it.analyteId, it.value, it.unit, it.reference?.high) })
    }
}
