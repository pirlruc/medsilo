package com.pirlruc.medsilo.ui.records.lab

import com.pirlruc.medsilo.data.ocr.ScanFailure
import com.pirlruc.medsilo.domain.lab.AnalyteCatalogue
import com.pirlruc.medsilo.domain.lab.AnalyteGroup
import com.pirlruc.medsilo.domain.lab.Comparator
import com.pirlruc.medsilo.domain.lab.LabFlag
import com.pirlruc.medsilo.domain.lab.LabIssue
import com.pirlruc.medsilo.domain.lab.parse.RowNote
import java.math.BigDecimal
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LabTextTest {
    private val pt = Locale.forLanguageTag("pt-PT")
    private val en = Locale.UK

    @Test
    fun everyEnumHasItsOwnString() {
        assertEquals(ScanFailure.entries.size, ScanFailure.entries.map(LabText::failure).toSet().size)
        assertEquals(LabMessage.entries.size, LabMessage.entries.map(LabText::message).toSet().size)
        assertEquals(LabIssue.entries.size, LabIssue.entries.map { LabText.issue(it).id }.toSet().size)
        assertEquals(LabFlag.entries.size, LabFlag.entries.map(LabText::flag).toSet().size)
        assertEquals(AnalyteGroup.entries.size, AnalyteGroup.entries.map(LabText::group).toSet().size)
        assertEquals(7, RowNote.entries.map(LabText::note).toSet().size)
        assertEquals(Comparator.entries.size, Comparator.entries.map(LabText::comparator).toSet().size)
        assertEquals(300, LabText.issue(LabIssue.TOO_MANY_ROWS).arg)
        assertEquals(12, LabText.maxPages)
    }

    @Test
    fun notesCollapseToDistinctLabels() {
        val labels = LabText.notes(setOf(RowNote.OCR_DIGIT_REPAIRED, RowNote.IMPLAUSIBLE_VALUE, RowNote.UNIT_ASSUMED))
        assertEquals(2, labels.size)
        assertTrue(LabText.notes(emptySet()).isEmpty())
    }

    @Test
    fun valuesAndRangesUseTheLocaleSeparatorAndNoInterpretation() {
        val row = LabSamples.stored(0, value = "0.9", reference = LabSamples.range("0.6", "1.1"))
        assertEquals("0,9 mg/dL", LabText.value(row, pt))
        assertEquals("0.9 mg/dL", LabText.value(row, en))
        assertEquals("< 0.5", LabText.value(row.copy(value = BigDecimal("0.5"), comparator = Comparator.LT, unit = ""), en))
        assertEquals("0,6 – 1,1", LabText.range(row.reference, pt))
        assertEquals("< 200", LabText.range(LabSamples.range(null, "200", highOpen = true), en))
        assertEquals("≤ 200", LabText.range(LabSamples.range(null, "200"), en))
        assertEquals("> 5", LabText.range(LabSamples.range("5", null, lowOpen = true), en))
        assertEquals("≥ 5", LabText.range(LabSamples.range("5", null), en))
        assertNull(LabText.range(LabSamples.range(null, null), en))
        assertNull(LabText.range(null, en))
    }

    @Test
    fun namesComeFromTheCatalogueInTheUiLanguage() {
        val glucose = AnalyteCatalogue.default.byId("glucose")!!
        assertEquals("Glicose", LabText.name(glucose, pt))
        assertEquals("Glucose", LabText.name(glucose, en))
        assertEquals("Glucose", LabText.name(LabSamples.stored(0, name = "GLU"), en))
        assertEquals("GLU", LabText.name(LabSamples.stored(0, analyteId = null, name = "GLU"), en))
        assertEquals("GLU", LabText.name(LabSamples.stored(0, analyteId = "retired_id", name = "GLU"), en))
    }

    @Test
    fun searchFoldsAccentsAndPutsCandidatesFirst() {
        val hits = LabText.search("potas", emptyList()).map { it.id }
        assertTrue("potassium" in hits)
        assertTrue(LabText.search("potássio", emptyList()).any { it.id == "potassium" })
        assertTrue(LabText.search("zzzz", emptyList()).isEmpty())
        val all = LabText.search("", listOf("potassium", "unknown"))
        assertEquals("potassium", all.first().id)
        assertEquals(AnalyteCatalogue.default.analytes.size, all.size)
    }

    @Test
    fun unitsAreTheCatalogueUnitsOfTheRowsTest() {
        assertTrue("mg/dL" in LabText.units("glucose"))
        assertTrue(LabText.units(null).isEmpty())
        assertTrue(LabText.units("retired_id").isEmpty())
    }
}
