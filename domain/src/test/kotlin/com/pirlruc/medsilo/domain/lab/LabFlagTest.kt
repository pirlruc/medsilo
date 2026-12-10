package com.pirlruc.medsilo.domain.lab

import io.kotest.property.Arb
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll
import java.math.BigDecimal
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class LabFlagTest {
    private fun ref(
        low: Int?,
        high: Int?,
        lowOpen: Boolean = false,
        highOpen: Boolean = false,
    ) = ReferenceRange(low?.let(::BigDecimal), high?.let(::BigDecimal), lowOpen, highOpen, "")

    private fun flag(
        value: Int,
        comparator: Comparator,
        reference: ReferenceRange?,
    ) = LabFlag.of(BigDecimal(value), comparator, reference)

    @Test
    fun pointValuesAgainstAClosedRange() {
        val r = ref(6, 10)
        assertEquals(LabFlag.BELOW_PRINTED_RANGE, flag(5, Comparator.NONE, r))
        assertEquals(LabFlag.ABOVE_PRINTED_RANGE, flag(11, Comparator.NONE, r))
        for (v in listOf(6, 8, 10)) assertEquals(LabFlag.WITHIN_PRINTED_RANGE, flag(v, Comparator.NONE, r))
    }

    @Test
    fun comparatorsAreOnlyDecidedWhenEveryAllowedValueAgrees() {
        val r = ref(6, 10)
        assertEquals(LabFlag.BELOW_PRINTED_RANGE, flag(5, Comparator.LT, r))
        assertEquals(LabFlag.BELOW_PRINTED_RANGE, flag(6, Comparator.LT, r))
        assertNull(flag(6, Comparator.LE, r))
        assertNull(flag(8, Comparator.LT, r))
        assertEquals(LabFlag.ABOVE_PRINTED_RANGE, flag(10, Comparator.GT, r))
        assertEquals(LabFlag.ABOVE_PRINTED_RANGE, flag(11, Comparator.GE, r))
        assertNull(flag(10, Comparator.GE, r))
        assertNull(flag(8, Comparator.GT, r))
        assertEquals(LabFlag.BELOW_PRINTED_RANGE, flag(5, Comparator.LE, r))
        assertEquals(LabFlag.WITHIN_PRINTED_RANGE, flag(5, Comparator.LT, ref(null, 10)))
        assertEquals(LabFlag.WITHIN_PRINTED_RANGE, flag(7, Comparator.GT, ref(6, null)))
        assertNull(flag(7, Comparator.GT, ref(null, 10)))
    }

    @Test
    fun openBoundsExcludeTheirOwnValue() {
        assertEquals(LabFlag.BELOW_PRINTED_RANGE, flag(6, Comparator.NONE, ref(6, null, lowOpen = true)))
        assertEquals(LabFlag.WITHIN_PRINTED_RANGE, flag(7, Comparator.NONE, ref(6, null, lowOpen = true)))
        assertEquals(LabFlag.ABOVE_PRINTED_RANGE, flag(10, Comparator.NONE, ref(null, 10, highOpen = true)))
        assertEquals(LabFlag.WITHIN_PRINTED_RANGE, flag(10, Comparator.NONE, ref(null, 10)))
        assertNull(flag(6, Comparator.GE, ref(6, null, lowOpen = true)))
        assertEquals(LabFlag.WITHIN_PRINTED_RANGE, flag(6, Comparator.GT, ref(6, null)))
        assertEquals(LabFlag.WITHIN_PRINTED_RANGE, flag(10, Comparator.LT, ref(null, 10)))
        assertEquals(LabFlag.WITHIN_PRINTED_RANGE, flag(6, Comparator.GT, ref(6, null, lowOpen = true)))
        assertNull(flag(10, Comparator.LE, ref(null, 10, highOpen = true)))
        assertEquals(LabFlag.WITHIN_PRINTED_RANGE, flag(10, Comparator.LT, ref(null, 10, highOpen = true)))
    }

    @Test
    fun nothingToCompareAgainst() {
        assertNull(flag(5, Comparator.NONE, null))
        assertNull(flag(5, Comparator.NONE, ref(null, null)))
        val result = LabResult("1", "r", null, 0, null, "x", Comparator.NONE, BigDecimal(5), "u", ref(6, 10))
        assertEquals(LabFlag.BELOW_PRINTED_RANGE, LabFlag.of(result))
    }

    @Test
    fun agreesWithABruteForceOracle() = runBlocking {
        val comparators = Arb.element(Comparator.entries.toList())
        checkAll(2000, Arb.int(0, 20), comparators, Arb.int(0, 20), Arb.int(0, 20), Arb.boolean(), Arb.boolean(), Arb.boolean(), Arb.boolean()) { v, cmp, a, b, lowOpen, highOpen, hasLow, hasHigh ->
            val low = if (hasLow) minOf(a, b) else null
            val high = if (hasHigh) maxOf(a, b) else null
            val reference = ref(low, high, lowOpen, highOpen)
            val result = flag(v, cmp, reference)
            val points = (-4..44).map { BigDecimal(it).divide(BigDecimal(2)) } + listOf(BigDecimal(-1000), BigDecimal(1000))
            val members = points.filter { p -> allowed(p, BigDecimal(v), cmp) }
            if (result != null) {
                for (p in members) assertEquals(result, oracle(p, reference), "$v $cmp $reference at $p")
            }
            if (cmp == Comparator.NONE && (hasLow || hasHigh)) assertNotNull(result)
        }
    }

    private fun allowed(
        p: BigDecimal,
        v: BigDecimal,
        cmp: Comparator,
    ): Boolean = when (cmp) {
        Comparator.NONE -> p.compareTo(v) == 0
        Comparator.LT -> p < v
        Comparator.LE -> p <= v
        Comparator.GT -> p > v
        Comparator.GE -> p >= v
    }

    private fun oracle(
        p: BigDecimal,
        r: ReferenceRange,
    ): LabFlag {
        val low = r.low
        val high = r.high
        val below = low != null && (p < low || (p.compareTo(low) == 0 && r.lowOpen))
        val above = high != null && (p > high || (p.compareTo(high) == 0 && r.highOpen))
        return if (below) {
            LabFlag.BELOW_PRINTED_RANGE
        } else if (above) {
            LabFlag.ABOVE_PRINTED_RANGE
        } else {
            LabFlag.WITHIN_PRINTED_RANGE
        }
    }
}
