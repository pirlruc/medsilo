package com.pirlruc.medsilo.domain.lab

import com.pirlruc.medsilo.domain.lab.parse.OcrDocument
import com.pirlruc.medsilo.domain.lab.parse.OcrLine
import com.pirlruc.medsilo.domain.lab.parse.OcrPage
import com.pirlruc.medsilo.domain.lab.parse.ParserLimits
import java.math.BigDecimal
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class LabResultValidatorTest {
    private fun draft(
        name: String = "Glicose",
        value: String = "95",
        unit: String = "mg/dL",
        low: String? = "70",
        high: String? = "110",
        analyte: String? = "glucose",
    ) = LabResultDraft(analyte, name, Comparator.NONE, value, unit, low, high)

    @Test
    fun cleanTrimsAndTurnsALoneCommaIntoAPoint() {
        val cleaned = LabResultValidator.clean(draft(name = "  Glicose \t em   jejum ", value = " 5,4 ", unit = " mg/dL ", low = "3,5", high = "1.234,5"))
        assertEquals("Glicose em jejum", cleaned.rawName)
        assertEquals("5.4", cleaned.value)
        assertEquals("mg/dL", cleaned.unit)
        assertEquals("3.5", cleaned.referenceLow)
        assertEquals("1.234,5", cleaned.referenceHigh)
        assertNull(LabResultValidator.clean(draft(low = null)).referenceLow)
        assertNull(LabResultValidator.clean(draft(high = null)).referenceHigh)
        assertEquals("a b", LabResultValidator.clean(draft(name = "a\u0007b")).rawName)
    }

    @Test
    fun checkReportsEveryProblem() {
        assertEquals(emptySet<LabIssue>(), LabResultValidator.check(draft()))
        assertEquals(setOf(LabIssue.NAME_BLANK), LabResultValidator.check(draft(name = " ")))
        assertEquals(setOf(LabIssue.NAME_TOO_LONG), LabResultValidator.check(draft(name = "x".repeat(81))))
        assertEquals(setOf(LabIssue.UNIT_TOO_LONG), LabResultValidator.check(draft(unit = "x".repeat(25))))
        assertEquals(setOf(LabIssue.ANALYTE_UNKNOWN), LabResultValidator.check(draft(analyte = "nope")))
        assertEquals(emptySet<LabIssue>(), LabResultValidator.check(draft(analyte = null)))
        assertEquals(setOf(LabIssue.RANGE_INVERTED), LabResultValidator.check(draft(low = "9", high = "3")))
        assertEquals(setOf(LabIssue.RANGE_INVALID), LabResultValidator.check(draft(low = "x")))
        assertEquals(setOf(LabIssue.RANGE_INVALID), LabResultValidator.check(draft(high = "1e3")))
        assertEquals(emptySet<LabIssue>(), LabResultValidator.check(draft(low = null, high = null)))
        for (bad in listOf("", "-", "1e3", "1,5", "1.2.3", "0.1234567890", "1234567890123456", "+1", " 1", "١")) {
            assertEquals(setOf(LabIssue.VALUE_INVALID), LabResultValidator.check(draft(value = bad)), bad)
        }
        for (good in listOf("0", "-0.5", "123456789012345", "0.123456789")) {
            assertEquals(emptySet<LabIssue>(), LabResultValidator.check(draft(value = good)), good)
        }
    }

    @Test
    fun batchIsCapped() {
        assertEquals(emptySet<LabIssue>(), LabResultValidator.checkBatch(List(LabResultValidator.MAX_ROWS) { draft() }))
        assertEquals(setOf(LabIssue.TOO_MANY_ROWS), LabResultValidator.checkBatch(List(LabResultValidator.MAX_ROWS + 1) { draft() }))
    }

    @Test
    fun toResultBuildsExactDecimals() {
        val result = LabResultValidator.toResult(draft(value = "95.50"), "id", "rec", "att", 3)
        assertNotNull(result)
        assertEquals(BigDecimal("95.50"), result!!.value)
        assertEquals(BigDecimal("70"), result.reference?.low)
        assertEquals("70 - 110", result.reference?.printed)
        assertEquals(3, result.sortOrder)
        assertNull(LabResultValidator.toResult(draft(low = null, high = null), "i", "r", null, 0)!!.reference)
        assertEquals("- 110", LabResultValidator.toResult(draft(low = null), "i", "r", null, 0)!!.reference?.printed)
        assertEquals("70 -", LabResultValidator.toResult(draft(high = null), "i", "r", null, 0)!!.reference?.printed)
        assertNull(LabResultValidator.toResult(draft(value = "x"), "i", "r", null, 0))
        assertNull(LabResultValidator.toResult(draft(name = ""), "i", "r", null, 0))
    }

    @Test
    fun comparatorSymbolsRoundTrip() {
        for (c in Comparator.entries) assertEquals(c, Comparator.fromSymbol(c.symbol))
        assertNull(Comparator.fromSymbol("~"))
    }

    @Test
    fun searchableTextIsBoundedAndClean() {
        val page = OcrPage(1, 1, listOf(OcrLine("Glicose\u0007 95"), OcrLine(""), OcrLine("b".repeat(50)), OcrLine("c".repeat(50))))
        assertEquals("Glicose 95\n" + "b".repeat(50), OcrText.join(OcrDocument(listOf(page, page)), ParserLimits(maxTotalChars = 70, maxLineChars = 60)))
        assertEquals("Glicose 95", OcrText.join(OcrDocument(listOf(OcrPage(1, 1, listOf(OcrLine("Glicose 95"))))), ParserLimits(maxPages = 1)))
        assertEquals("", OcrText.join(OcrDocument(emptyList())))
        assertEquals("a", OcrText.join(OcrDocument(listOf(OcrPage(1, 1, listOf(OcrLine("a"), OcrLine("b")))).take(1)), ParserLimits(maxLinesPerPage = 1)))
    }
}
