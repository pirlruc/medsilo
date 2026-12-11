package com.pirlruc.medsilo.domain.lab.trend

import com.pirlruc.medsilo.domain.lab.AnalyteCatalogue
import com.pirlruc.medsilo.domain.lab.Comparator
import com.pirlruc.medsilo.domain.lab.LabFlag
import com.pirlruc.medsilo.domain.lab.ReferenceRange
import java.math.BigDecimal
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class TrendBuilderTest {
    private val catalogue = AnalyteCatalogue.default
    private val glucose = catalogue.byId("glucose")!!

    private fun row(
        id: String,
        day: Long,
        value: String,
        unit: String = "mg/dL",
        comparator: Comparator = Comparator.NONE,
        reference: ReferenceRange? = null,
    ) = TrendRow(id, "rec-$id", day, comparator, BigDecimal(value), unit, reference)

    private fun ref(low: String?, high: String?, printed: String = "printed") = ReferenceRange(low?.let(::BigDecimal), high?.let(::BigDecimal), false, false, printed)

    @Test
    fun convertsToTheCanonicalUnitOnceAndKeepsWhatWasPrinted() {
        val trend = TrendBuilder.build(catalogue, glucose, listOf(row("a", 10, "5.4", "mmol/L", reference = ref("3.9", "5.6", "3.9 - 5.6"))))
        val p = trend.points.single()
        assertEquals(BigDecimal("97"), p.value)
        assertEquals(BigDecimal("5.4"), p.printedValue)
        assertEquals("mmol/L", p.printedUnit)
        val converted = requireNotNull(p.reference)
        assertEquals(BigDecimal("70"), converted.low)
        assertEquals(BigDecimal("101"), converted.high)
        assertEquals("3.9 - 5.6", converted.printed)
        assertEquals(LabFlag.WITHIN_PRINTED_RANGE, p.flag)
        assertEquals("rec-a", p.recordId)
        assertEquals(emptyList<UnplottedResult>(), trend.unplotted)
    }

    @Test
    fun orderIsByDayThenInput() {
        val rows = listOf(row("c", 30, "90"), row("a", 10, "91"), row("b", 10, "92"))
        assertEquals(listOf("a", "b", "c"), TrendBuilder.build(catalogue, glucose, rows).points.map { it.resultId })
    }

    @Test
    fun unknownUnitsAndEmptyUnitsAreListedNotGuessed() {
        val rows = listOf(row("a", 1, "5", "g/L", Comparator.LT, ref("1", "2")), row("b", 2, "5", ""), row("c", 3, "96"))
        val trend = TrendBuilder.build(catalogue, glucose, rows)
        assertEquals(listOf("c"), trend.points.map { it.resultId })
        assertEquals(listOf("a", "b"), trend.unplotted.map { it.resultId })
        val a = trend.unplotted[0]
        assertEquals(UnplottedReason.UNIT_NOT_IN_CATALOGUE, a.reason)
        assertEquals(BigDecimal("5"), a.printedValue)
        assertEquals("g/L", a.printedUnit)
        assertEquals(Comparator.LT, a.comparator)
        assertNull(trend.unplotted[1].reference)
        assertEquals("rec-a", a.recordId)
        assertEquals(1L, a.epochDay)
        assertNotNull(a.reference)
    }

    @Test
    fun anUnitlessAnalyteKeepsItsEmptyUnit() {
        val inr = catalogue.byId("inr")!!
        val trend = TrendBuilder.build(catalogue, inr, listOf(row("a", 1, "1.1", "")))
        assertEquals(BigDecimal("1.1"), trend.points.single().value)
    }

    @Test
    fun anAnalyteOutsideTheCatalogueHasNoPlottedPoints() {
        val other = AnalyteCatalogue.of(emptyList())
        val trend = TrendBuilder.build(other, glucose, listOf(row("a", 1, "96")))
        assertEquals(emptyList<TrendPoint>(), trend.points)
        assertEquals(UnplottedReason.UNIT_NOT_IN_CATALOGUE, trend.unplotted.single().reason)
    }

    @Test
    fun hostileScalesAreListedAsNotConvertible() {
        val huge = TrendRow("h", "r", 1, Comparator.NONE, BigDecimal.valueOf(1, Int.MIN_VALUE), "mg/dL", null)
        val tiny = TrendRow("t", "r", 1, Comparator.NONE, BigDecimal.valueOf(1, 31), "mg/dL", null)
        val badBound = row("b", 1, "96", reference = ReferenceRange(BigDecimal.valueOf(1, 99), BigDecimal.TEN, false, false, "x"))
        val trend = TrendBuilder.build(catalogue, glucose, listOf(huge, tiny, badBound))
        assertEquals(listOf(UnplottedReason.VALUE_NOT_CONVERTIBLE, UnplottedReason.VALUE_NOT_CONVERTIBLE), trend.unplotted.map { it.reason })
        assertNull(trend.points.single().reference)
    }

    @Test
    fun openAndOneSidedReferencesConvert() {
        val r = ReferenceRange(null, BigDecimal("5.6"), false, true, "< 5.6")
        val p = TrendBuilder.build(catalogue, glucose, listOf(row("a", 1, "5.0", "mmol/L", reference = r))).points.single()
        val converted = requireNotNull(p.reference)
        assertNull(converted.low)
        assertEquals(BigDecimal("101"), converted.high)
        assertEquals(true, converted.highOpen)
    }

    @Test
    fun theRawFlagAgreesWithTheFlagOnConvertedNumbersForEveryCatalogueUnit() {
        val canonicalRange = ReferenceRange(BigDecimal(100), BigDecimal(200), false, false, "100-200")
        for (analyte in catalogue.analytes) {
            for (unit in analyte.units) {
                fun inUnit(canonical: Int) = catalogue.fromCanonical(analyte, unit, BigDecimal(canonical), 6)
                val raw = ReferenceRange(inUnit(100), inUnit(200), false, false, "raw")
                for ((canonical, expected) in listOf(
                    50 to LabFlag.BELOW_PRINTED_RANGE,
                    150 to LabFlag.WITHIN_PRINTED_RANGE,
                    250 to LabFlag.ABOVE_PRINTED_RANGE,
                )) {
                    val row = TrendRow("r", "rec", 1, Comparator.NONE, inUnit(canonical), unit.symbol, raw)
                    val p = TrendBuilder.build(catalogue, analyte, listOf(row)).points.single()
                    assertEquals(expected, p.flag, "${analyte.id} ${unit.symbol}")
                    assertEquals(expected, LabFlag.of(p.value, p.comparator, p.reference), "${analyte.id} ${unit.symbol} converted")
                    assertEquals(0, canonicalRange.low!!.compareTo(p.reference!!.low!!))
                }
            }
        }
    }
}
