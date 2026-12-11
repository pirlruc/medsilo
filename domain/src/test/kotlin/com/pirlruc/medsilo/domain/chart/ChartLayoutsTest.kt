package com.pirlruc.medsilo.domain.chart

import io.kotest.property.Arb
import io.kotest.property.arbitrary.double
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ChartLayoutsTest {
    private val labeler = TickLabeler { axis, value -> "${axis.name}:$value" }

    private fun pt(x: Double, y: Double, key: String = "k") = ChartPoint(x, y, PointMark.EXACT, null, key)

    private fun model(vararg points: ChartPoint, band: ChartBand = ChartBand.None) = ChartModel(listOf(ChartSeries("s", points.toList())), band)

    private fun layout(model: ChartModel, x: Int = 6, y: Int = 5) = ChartLayouts.of(model, x, y, labeler)

    @Test
    fun yDomainIsPaddedEightPercentAndTicksAreNice() {
        val l = layout(model(pt(100.0, 10.0), pt(110.0, 20.0)))
        assertEquals(9.2, l.yMin, 1e-9)
        assertEquals(20.8, l.yMax, 1e-9)
        assertEquals(listOf(10.0, 15.0, 20.0), l.yTicks.map { it.value })
        assertEquals("Y:10.0", l.yTicks[0].label)
        assertEquals(100 - 0.4, l.xMin, 1e-9)
        assertEquals(110 + 0.4, l.xMax, 1e-9)
        assertEquals("X:${l.xTicks.first().value}", l.xTicks.first().label)
        assertTrue(l.xTicks.size <= 6)
    }

    @Test
    fun barsAndBandsWidenTheYDomainWhenFinite() {
        val bars = ChartBand.PerPoint(listOf(ChartBar(5.0, 0.0, null), ChartBar(6.0, null, 100.0), ChartBar(7.0, Double.NaN, 50.0)))
        val a = layout(model(pt(5.0, 40.0), pt(6.0, 60.0), band = bars))
        assertEquals(0.0 - 8.0, a.yMin, 1e-9)
        assertEquals(108.0, a.yMax, 1e-9)
        val fixed = layout(model(pt(1.0, 5.0), pt(2.0, 6.0), band = ChartBand.Fixed(70.0, 180.0)))
        assertEquals(5.0 - 175 * 0.08, fixed.yMin, 1e-9)
        assertEquals(180.0 + 175 * 0.08, fixed.yMax, 1e-9)
    }

    @Test
    fun aSinglePointIsCentredWithOneStepOnEachSide() {
        val l = layout(model(pt(100.0, 50.0)))
        assertEquals(99.0, l.xMin, 0.0)
        assertEquals(101.0, l.xMax, 0.0)
        assertEquals(listOf(99.0, 100.0, 101.0), l.xTicks.map { it.value })
        assertEquals(50.0 - 4.0, l.yMin, 1e-9)
        assertEquals(50.0 + 4.0, l.yMax, 1e-9)
        val zero = layout(model(pt(100.0, 0.0)))
        assertEquals(-1.0, zero.yMin, 0.0)
        assertEquals(1.0, zero.yMax, 0.0)
    }

    @Test
    fun emptyAndNonFiniteModelsGiveTheUnitDomainAndNoTicks() {
        val empty = layout(ChartModel(emptyList(), ChartBand.None))
        assertEquals(listOf(0.0, 1.0, 0.0, 1.0), listOf(empty.xMin, empty.xMax, empty.yMin, empty.yMax))
        assertEquals(emptyList<AxisTick>(), empty.xTicks + empty.yTicks)
        val bad = layout(model(pt(Double.NaN, Double.POSITIVE_INFINITY)))
        assertEquals(emptyList<AxisTick>(), bad.xTicks + bad.yTicks)
    }

    @Test
    fun tickLimitsAndHugeMagnitudes() {
        val m = model(pt(0.0, 0.0), pt(10.0, 1.0))
        assertEquals(emptyList<AxisTick>(), layout(m, 0, 0).xTicks + layout(m, 0, 0).yTicks)
        assertEquals(1, layout(m, 6, 1).yTicks.size)
        assertEquals(emptyList<AxisTick>(), layout(model(pt(0.0, 1e20), pt(1.0, 1e20 + 1e5))).yTicks)
        assertEquals(emptyList<AxisTick>(), layout(model(pt(0.0, -1e308), pt(1.0, 1e308))).yTicks)
        // x range narrower than one day has no whole-day tick
        assertEquals(emptyList<AxisTick>(), layout(model(pt(10.2, 1.0), pt(10.4, 2.0))).xTicks)
    }

    @Test
    fun valueTicksAreAscendingInsideTheDomainAndWithinTheLimit() {
        runBlocking {
            checkAll(Arb.double(-1e6, 1e6), Arb.double(0.0, 1e6), Arb.int(1..12)) { start, span, limit ->
                val l = layout(model(pt(1.0, start), pt(2.0, start + span)), 6, limit)
                assertTrue(l.yTicks.size <= limit)
                assertEquals(l.yTicks.sortedBy { it.value }, l.yTicks)
                for (t in l.yTicks) assertTrue(t.value >= l.yMin - 1e-6 * (1 + kotlin.math.abs(l.yMin)) && t.value <= l.yMax + 1e-6 * (1 + kotlin.math.abs(l.yMax)))
            }
        }
    }

    @Test
    fun continuousBandWhenEveryPointHasTheSameBar() {
        val same = ChartBand.PerPoint(listOf(ChartBar(1.0, 70.0, 100.0), ChartBar(2.0, 70.0, 100.0)))
        assertEquals(ChartBand.Fixed(70.0, 100.0), model(pt(1.0, 80.0), pt(2.0, 90.0), band = same).continuousBand())
        assertEquals(null, model(pt(1.0, 80.0), pt(2.0, 90.0), pt(3.0, 85.0), band = same).continuousBand())
        val differ = ChartBand.PerPoint(listOf(ChartBar(1.0, 70.0, 100.0), ChartBar(2.0, 70.0, 110.0)))
        assertEquals(null, model(pt(1.0, 80.0), pt(2.0, 90.0), band = differ).continuousBand())
        assertEquals(null, model(pt(1.0, 80.0), band = ChartBand.PerPoint(emptyList())).continuousBand())
        assertEquals(null, model(pt(1.0, 80.0), band = ChartBand.None).continuousBand())
        assertEquals(null, model(pt(1.0, 80.0), band = ChartBand.Fixed(1.0, 2.0)).continuousBand())
    }
}
