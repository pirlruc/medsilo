package com.pirlruc.medsilo.domain.reading

import com.pirlruc.medsilo.domain.lab.AnalyteCatalogue
import com.pirlruc.medsilo.domain.reading.ReadingTestData.reading
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import java.math.BigDecimal
import java.time.Instant
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class GlucoseStatsTest {
    private val catalogue = AnalyteCatalogue.default
    private val range = GlucoseRange.DEFAULT

    private fun stats(readings: List<Reading>) = GlucoseStatsCalculator.of(readings, range, catalogue)

    private fun mg(vararg values: Int) = values.mapIndexed { i, v -> reading("r$i", v.toString()) }

    @Test
    fun emptyAndForeignReadingsGiveNoStatistics() {
        val empty = stats(emptyList())
        assertEquals(0, empty.count)
        assertNull(empty.meanMgdl)
        assertNull(empty.belowPct)
        val foreign = listOf(reading("w", "70", "kg", kind = ReadingKind.WEIGHT), reading("u", "5", "g/L"))
        assertEquals(empty, stats(foreign))
    }

    @Test
    fun countMeanMinMaxAndShares() {
        val s = stats(mg(60, 70, 100, 180, 200, 250))
        assertEquals(6, s.count)
        assertEquals(BigDecimal("143.33"), s.meanMgdl)
        assertEquals(BigDecimal("60.00"), s.minMgdl)
        assertEquals(BigDecimal("250.00"), s.maxMgdl)
        assertEquals(listOf(1, 3, 2), listOf(s.below, s.within, s.above))
        assertEquals(BigDecimal("16.7"), s.belowPct)
        assertEquals(BigDecimal("50.0"), s.withinPct)
        assertEquals(BigDecimal("33.3"), s.abovePct)
    }

    @Test
    fun bothEndsOfTheRangeAreWithin() {
        val s = stats(mg(70, 180))
        assertEquals(listOf(0, 2, 0), listOf(s.below, s.within, s.above))
    }

    @Test
    fun mmolReadingsAreConvertedOnceBeforeAveraging() {
        val s = stats(listOf(reading("a", "5.0", "mmol/L"), reading("b", "100")))
        assertEquals(BigDecimal("95.04"), s.meanMgdl)
        assertEquals(BigDecimal("90.08"), s.minMgdl)
    }

    @Test
    fun permutationInvariantAndOrdered() {
        runBlocking {
            checkAll(Arb.list(Arb.int(10..600), 1..40), Arb.long()) { values, seed ->
                val list = mg(*values.toIntArray())
                val a = stats(list)
                assertEquals(a, stats(list.shuffled(Random(seed))))
                assertTrue(a.minMgdl!! <= a.meanMgdl!! && a.meanMgdl <= a.maxMgdl!!)
                assertEquals(a.count, a.below + a.within + a.above)
                assertEquals(values.size, a.count)
            }
        }
    }

    @Test
    fun mmolValuesKeepTheOrderingAfterRounding() {
        runBlocking {
            checkAll(Arb.list(Arb.int(5..300), 1..30)) { tenths ->
                val list = tenths.mapIndexed { i, t -> reading("r$i", BigDecimal(t).movePointLeft(1).toPlainString(), "mmol/L") }
                val a = stats(list)
                assertTrue(a.minMgdl!! <= a.meanMgdl!! && a.meanMgdl <= a.maxMgdl!!)
                assertEquals(a.count, a.below + a.within + a.above)
            }
        }
    }

    @Test
    fun dailySummariesGroupByLocalDayInTheOffsetInForce() {
        // Europe/Lisbon: the clocks go forward on 2026-03-29 01:00 UTC. 23:30 UTC on the 28th is still the 28th at +0,
        // 00:30 UTC on the 29th is the 29th at +0, and 02:30 UTC on the 29th is 03:30 local (+1h) still the 29th.
        val day28 = Instant.parse("2026-03-28T23:30:00Z")
        val day29a = Instant.parse("2026-03-29T00:30:00Z")
        val day29b = Instant.parse("2026-03-29T02:30:00Z")
        val lateUtcButNextLocal = Instant.parse("2026-03-29T23:30:00Z")
        val readings = listOf(
            reading("a", "100", at = day28, offsetSec = 0),
            reading("b", "120", at = day29a, offsetSec = 0),
            reading("c", "140", at = day29b, offsetSec = 3600),
            reading("d", "160", at = lateUtcButNextLocal, offsetSec = 3600),
            reading("w", "70", "kg", kind = ReadingKind.WEIGHT),
        )
        val days = GlucoseStatsCalculator.daily(readings.shuffled(Random(1)), catalogue)
        assertEquals(listOf(20540L, 20541L, 20542L), days.map { it.epochDay })
        assertEquals(listOf(1, 2, 1), days.map { it.count })
        assertEquals(BigDecimal("130.00"), days[1].meanMgdl)
        assertEquals(BigDecimal("120.00"), days[1].minMgdl)
        assertEquals(BigDecimal("140.00"), days[1].maxMgdl)
        val before = reading("y", "1", at = Instant.parse("2025-01-01T00:30:00Z"), offsetSec = -3600)
        assertEquals(20088L, GlucoseStatsCalculator.localDay(before))
    }

    @Test
    fun noReadingsNoDays() {
        assertEquals(emptyList<DailySummary>(), GlucoseStatsCalculator.daily(emptyList(), catalogue))
    }

    @Test
    fun displayConversionMatchesTheCatalogue() {
        assertEquals(BigDecimal("5.0"), GlucoseDisplay.toDisplay(BigDecimal("90.08"), GlucoseUnit.MMOL_L, catalogue))
        assertEquals(BigDecimal("96"), GlucoseDisplay.toDisplay(BigDecimal("95.6"), GlucoseUnit.MG_DL, catalogue))
        assertEquals(BigDecimal("90.0800"), GlucoseDisplay.mgdlOf(BigDecimal("5"), "mmol/L", catalogue))
        assertEquals(BigDecimal("90"), GlucoseDisplay.mgdlOf(BigDecimal("5"), "mmol/L", catalogue, 0))
        assertNull(GlucoseDisplay.mgdlOf(BigDecimal("5"), "g/L", catalogue))
        assertNull(GlucoseDisplay.mgdl(reading("w", "70", "kg", kind = ReadingKind.WEIGHT), catalogue))
        val none = AnalyteCatalogue.of(emptyList())
        assertNull(GlucoseDisplay.mgdlOf(BigDecimal("5"), "mg/dL", none))
        assertNull(GlucoseDisplay.toDisplay(BigDecimal("90"), GlucoseUnit.MG_DL, none))
        assertEquals(null, GlucoseDisplay.rangeFromDisplay(BigDecimal("3.9"), BigDecimal("10"), GlucoseUnit.MMOL_L, none))
    }

    @Test
    fun everyWholeMgdlRoundTripsThroughMmol() {
        for (mg in 10..1500) {
            val mmol = GlucoseDisplay.toDisplay(BigDecimal(mg), GlucoseUnit.MMOL_L, catalogue)!!
            val back = GlucoseDisplay.mgdlOf(mmol, "mmol/L", catalogue, 0)!!
            assertTrue(back.subtract(BigDecimal(mg)).abs() <= BigDecimal(1), "$mg -> $mmol -> $back")
        }
    }

    @Test
    fun rangeIsKeptExactlyAsEnteredAndValidatedInMgdl() {
        val mmol = GlucoseDisplay.rangeFromDisplay(BigDecimal("3.9"), BigDecimal("10.0"), GlucoseUnit.MMOL_L, catalogue)
        assertEquals(GlucoseRange(BigDecimal("3.9"), BigDecimal("10.0"), GlucoseUnit.MMOL_L), mmol)
        assertEquals(BigDecimal("10.0"), mmol!!.high)
        val mg = GlucoseDisplay.rangeFromDisplay(BigDecimal("70"), BigDecimal("180"), GlucoseUnit.MG_DL, catalogue)
        assertEquals(GlucoseRange.DEFAULT, mg)
        val bad = { l: String, h: String, u: GlucoseUnit -> GlucoseDisplay.rangeFromDisplay(BigDecimal(l), BigDecimal(h), u, catalogue) }
        assertNull(bad("0", "180", GlucoseUnit.MG_DL))
        assertNull(bad("-5", "180", GlucoseUnit.MG_DL))
        assertNull(bad("180", "70", GlucoseUnit.MG_DL))
        assertNull(bad("70", "70", GlucoseUnit.MG_DL))
        assertNull(bad("5", "180", GlucoseUnit.MG_DL))
        assertNull(bad("70", "1600", GlucoseUnit.MG_DL))
        assertNull(bad("0.1", "10", GlucoseUnit.MMOL_L))
        assertNull(bad("3.9", "100", GlucoseUnit.MMOL_L))
    }

    @Test
    fun aReadingEqualToABoundInTheRangesOwnUnitIsWithin() {
        val mmolRange = GlucoseRange(BigDecimal("3.9"), BigDecimal("10.0"), GlucoseUnit.MMOL_L)
        val atEdges = listOf(reading("lo", "3.9", "mmol/L"), reading("hi", "10.0", "mmol/L"))
        val a = GlucoseStatsCalculator.of(atEdges, mmolRange, catalogue)
        assertEquals(listOf(0, 2, 0), listOf(a.below, a.within, a.above))
        val b = GlucoseStatsCalculator.of(mg(70, 180), range, catalogue)
        assertEquals(listOf(0, 2, 0), listOf(b.below, b.within, b.above))
        val outside = GlucoseStatsCalculator.of(listOf(reading("lo", "3.8", "mmol/L"), reading("hi", "10.1", "mmol/L")), mmolRange, catalogue)
        assertEquals(listOf(1, 0, 1), listOf(outside.below, outside.within, outside.above))
    }

    @Test
    fun aMgdlReadingIsComparedWithAMmolRangeOnTheSameScale() {
        val mmolRange = GlucoseRange(BigDecimal("3.9"), BigDecimal("10.0"), GlucoseUnit.MMOL_L)
        val s = GlucoseStatsCalculator.of(mg(70, 71, 180, 181), mmolRange, catalogue)
        assertEquals(listOf(1, 2, 1), listOf(s.below, s.within, s.above))
    }

    @Test
    fun anUnknownCatalogueGivesNoStatistics() {
        val none = AnalyteCatalogue.of(emptyList())
        assertEquals(0, GlucoseStatsCalculator.of(mg(100), range, none).count)
        assertNull(GlucoseDisplay.boundsMgdl(range, none))
        assertNull(GlucoseDisplay.rangeFromDisplay(BigDecimal(3), BigDecimal(9), GlucoseUnit.MMOL_L, none))
    }

    @Test
    fun defaultRangeIs70To180() {
        assertEquals(BigDecimal(70), GlucoseRange.DEFAULT.low)
        assertEquals(BigDecimal(180), GlucoseRange.DEFAULT.high)
        assertEquals(GlucoseUnit.MG_DL, GlucoseRange.DEFAULT.unit)
    }
}
