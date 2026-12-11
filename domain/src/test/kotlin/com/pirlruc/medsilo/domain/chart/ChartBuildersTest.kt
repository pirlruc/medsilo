package com.pirlruc.medsilo.domain.chart

import com.pirlruc.medsilo.domain.lab.AnalyteCatalogue
import com.pirlruc.medsilo.domain.lab.Comparator
import com.pirlruc.medsilo.domain.lab.ReferenceRange
import com.pirlruc.medsilo.domain.lab.trend.TrendBuilder
import com.pirlruc.medsilo.domain.lab.trend.TrendRow
import com.pirlruc.medsilo.domain.reading.GlucoseRange
import com.pirlruc.medsilo.domain.reading.GlucoseUnit
import com.pirlruc.medsilo.domain.reading.ReadingKind
import com.pirlruc.medsilo.domain.reading.ReadingTestData.reading
import java.math.BigDecimal
import java.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ChartBuildersTest {
    private val catalogue = AnalyteCatalogue.default
    private val glucose = catalogue.byId("glucose")!!

    private fun row(id: String, day: Long, value: String, comparator: Comparator = Comparator.NONE, ref: ReferenceRange? = null) = TrendRow(id, "rec", day, comparator, BigDecimal(value), "mg/dL", ref)

    private fun range(low: String?, high: String?) = ReferenceRange(low?.let(::BigDecimal), high?.let(::BigDecimal), false, false, "p")

    @Test
    fun trendModelCarriesMarksFlagsAndPerPointBars() {
        val rows = listOf(
            row("a", 10, "90", ref = range("70", "100")),
            row("b", 20, "60", Comparator.LT, range("70", null)),
            row("c", 30, "120", Comparator.GE, range(null, "100")),
            row("d", 40, "95", Comparator.LE, null),
            row("e", 50, "95", Comparator.GT, range(null, null)),
        )
        val model = TrendCharts.model(TrendBuilder.build(catalogue, glucose, rows))
        val pts = model.series.single().points
        assertEquals(listOf(PointMark.EXACT, PointMark.BELOW_LIMIT, PointMark.ABOVE_LIMIT, PointMark.BELOW_LIMIT, PointMark.ABOVE_LIMIT), pts.map { it.mark })
        assertEquals(listOf(false, true, true, null, null), pts.map { it.outsidePrinted })
        assertEquals(listOf("a", "b", "c", "d", "e"), pts.map { it.key })
        assertEquals(listOf(10.0, 20.0, 30.0, 40.0, 50.0), pts.map { it.x })
        assertEquals(90.0, pts[0].y, 0.0)
        val bars = (model.band as ChartBand.PerPoint).bars
        assertEquals(listOf(ChartBar(10.0, 70.0, 100.0), ChartBar(20.0, 70.0, null), ChartBar(30.0, null, 100.0)), bars)
        assertNull(model.continuousBand())
    }

    @Test
    fun trendWithoutRangesHasNoBand() {
        val model = TrendCharts.model(TrendBuilder.build(catalogue, glucose, listOf(row("a", 1, "90"))))
        assertEquals(ChartBand.None, model.band)
    }

    @Test
    fun identicalRangesCollapseToOneBand() {
        val rows = listOf(row("a", 1, "90", ref = range("70", "100")), row("b", 2, "95", ref = range("70", "100")))
        assertEquals(ChartBand.Fixed(70.0, 100.0), TrendCharts.model(TrendBuilder.build(catalogue, glucose, rows)).continuousBand())
    }

    @Test
    fun glucoseModelInTheDisplayUnitWithAFixedBand() {
        val at = Instant.parse("2026-03-29T12:00:00Z")
        val rs = listOf(
            reading("b", "5.0", "mmol/L", at = at.plusSeconds(3600), offsetSec = 3600),
            reading("a", "60", at = at, offsetSec = 3600),
            reading("c", "200", at = at.plusSeconds(7200), offsetSec = 3600),
            reading("u", "5", "g/L", at = at),
            reading("w", "70", "kg", kind = ReadingKind.WEIGHT),
        )
        val mg = ChartModelsGlucose.of(rs, GlucoseUnit.MG_DL)
        val pts = mg.series.single().points
        assertEquals(listOf("a", "b", "c"), pts.map { it.key })
        assertEquals(listOf(60.0, 90.0, 200.0), pts.map { it.y })
        assertEquals(listOf(true, false, true), pts.map { it.outsidePrinted })
        assertEquals(ChartBand.Fixed(70.0, 180.0), mg.band)
        assertEquals((at.epochSecond + 3600) / 86_400.0, pts[0].x, 0.0)
        val mmol = ChartModelsGlucose.of(rs, GlucoseUnit.MMOL_L)
        assertEquals(listOf(3.3, 5.0, 11.1), mmol.series.single().points.map { it.y })
        assertEquals(ChartBand.Fixed(3.9, 10.0), mmol.band)
        val mmolRange = GlucoseRange(BigDecimal("3.9"), BigDecimal("10.0"), GlucoseUnit.MMOL_L)
        val inMmol = ReadingCharts.glucose(rs, mmolRange, GlucoseUnit.MMOL_L, catalogue)
        assertEquals(ChartBand.Fixed(3.9, 10.0), inMmol.band)
        assertEquals(listOf(true, false, true), inMmol.series.single().points.map { it.outsidePrinted })
        val mgdlOfMmol = ReadingCharts.glucose(rs, mmolRange, GlucoseUnit.MG_DL, catalogue)
        assertEquals(ChartBand.Fixed(70.0, 180.0), mgdlOfMmol.band)
        val none = ReadingCharts.glucose(rs, GlucoseRange.DEFAULT, GlucoseUnit.MG_DL, AnalyteCatalogue.of(emptyList()))
        assertEquals(emptyList<ChartPoint>(), none.series.single().points)
        assertEquals(ChartBand.Fixed(70.0, 180.0), none.band)
        val noCatalogue = ReadingCharts.glucose(rs, mmolRange, GlucoseUnit.MG_DL, AnalyteCatalogue.of(emptyList()))
        assertEquals(ChartBand.None, noCatalogue.band)
    }

    @Test
    fun bloodPressureAndWeightModels() {
        val t = Instant.parse("2026-05-01T08:00:00Z")
        val bp = listOf(
            reading("p2", "130", "mmHg", at = t.plusSeconds(60), kind = ReadingKind.BLOOD_PRESSURE, value2 = "85"),
            reading("p1", "120", "mmHg", at = t, kind = ReadingKind.BLOOD_PRESSURE, value2 = "80"),
            reading("p3", "125", "mmHg", at = t.plusSeconds(120), kind = ReadingKind.BLOOD_PRESSURE),
            reading("g", "90"),
        )
        val m = ReadingCharts.bloodPressure(bp)
        assertEquals(listOf("systolic", "diastolic"), m.series.map { it.id })
        assertEquals(listOf(120.0, 130.0, 125.0), m.series[0].points.map { it.y })
        assertEquals(listOf(80.0, 85.0), m.series[1].points.map { it.y })
        assertEquals(ChartBand.None, m.band)
        val w = ReadingCharts.weight(listOf(reading("w1", "72.4", "kg", kind = ReadingKind.WEIGHT), reading("g", "90")))
        assertEquals(listOf(72.4), w.series.single().points.map { it.y })
        assertEquals("w1", w.series.single().points.single().key)
    }

    @Test
    fun markOfCoversEveryComparator() {
        assertEquals(PointMark.BELOW_LIMIT, TrendCharts.markOf(Comparator.LT))
        assertEquals(PointMark.ABOVE_LIMIT, TrendCharts.markOf(Comparator.GT))
    }
}

private object ChartModelsGlucose {
    fun of(readings: List<com.pirlruc.medsilo.domain.reading.Reading>, unit: GlucoseUnit): ChartModel = ReadingCharts.glucose(readings, GlucoseRange.DEFAULT, unit, AnalyteCatalogue.default)
}
