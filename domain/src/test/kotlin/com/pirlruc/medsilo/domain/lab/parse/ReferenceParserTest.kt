package com.pirlruc.medsilo.domain.lab.parse

import com.pirlruc.medsilo.domain.lab.ReferenceRange
import java.math.BigDecimal
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ReferenceParserTest {
    private fun read(
        text: String,
        countUnit: Boolean = false,
    ): ReferenceOutcome = ReferenceParser.parse(text.split(' ').filter { it.isNotEmpty() }, countUnit)

    private fun range(text: String): ReferenceRange = (read(text) as ReferenceOutcome.Found).range

    private fun bounds(text: String): List<Any?> = range(text).let { listOf(it.low?.toPlainString(), it.high?.toPlainString(), it.lowOpen, it.highOpen) }

    @Test
    fun rangesAreInclusive() {
        val closed = listOf("70", "110", false, false)
        assertEquals(closed, bounds("70 - 110"))
        assertEquals(closed, bounds("70-110"))
        assertEquals(closed, bounds("70 a 110"))
        assertEquals(closed, bounds("(70 - 110)"))
        assertEquals(closed, bounds("mg/dL 70 - 110"))
        assertEquals(listOf("3.5", "5.0", false, false), bounds("[3,5 - 5,0]"))
        assertEquals(listOf("4.0", "11.0", false, false), bounds("x10^9/L 4,0 - 11,0"))
        assertEquals(listOf("-5", "5", false, false), bounds("-5 - 5"))
        assertEquals(listOf("5", "10", false, false), bounds("+5 - 10"))
        assertEquals(listOf("5", "7", false, false), bounds("+ 5 - 7"))
        assertEquals("70 - 110", range("70 - 110").printed)
    }

    @Test
    fun oneSidedBounds() {
        assertEquals(listOf(null, "200", false, true), bounds("< 200"))
        assertEquals(listOf(null, "5", false, true), bounds("<5"))
        assertEquals(listOf(null, "41", false, false), bounds("<= 41"))
        assertEquals(listOf("40", null, true, false), bounds("> 40"))
        assertEquals(listOf("40", null, false, false), bounds(">= 40"))
        assertEquals(listOf(null, "200", false, true), bounds("inferior a 200"))
        assertEquals(listOf("40", null, true, false), bounds("Superior a 40"))
        assertEquals(listOf(null, "200", false, false), bounds("até 200"))
        assertEquals(listOf(null, "5", false, false), bounds("max 5"))
        assertEquals(listOf("3", null, false, false), bounds("min 3"))
        assertEquals(listOf(null, "5", false, true), bounds("< a 5"))
        assertEquals(listOf(null, "5", false, true), bounds("inferior 5"))
    }

    @Test
    fun severalRangesAreNeverGuessed() {
        for (text in listOf("Desejavel < 200 Limite 200-239 Elevado > 240", "H: 13-17 M: 12-15", "70 80 90", "70 - 80 - 90", "5 5", "110 - 70", "1,2,3 - 5", "< 5 6", "5 < 6", "5 5 -")) {
            val outcome = read(text)
            assertTrue(outcome is ReferenceOutcome.Ambiguous, text)
        }
        assertEquals("< 200 200-239 > 240", (read("Desejavel < 200 Limite 200-239 Elevado > 240") as ReferenceOutcome.Ambiguous).printed)
    }

    @Test
    fun noReferenceWhenThereIsNoBound() {
        for (text in listOf("", "mg/dL", "5", "5 -", "5 <", "a 5", "1E5 - 3", "H L *", "< 5 -", "5 +")) {
            assertEquals(ReferenceOutcome.None, read(text), text)
        }
    }

    @Test
    fun countUnitReadsThousands() {
        val r = (read("150.000 - 400.000", countUnit = true) as ReferenceOutcome.Found).range
        assertEquals(BigDecimal("150000"), r.low)
        assertEquals(BigDecimal("400000"), r.high)
        val plain = (read("150.000 - 400.000") as ReferenceOutcome.Found).range
        assertEquals(BigDecimal("150.000"), plain.low)
    }

    @Test
    fun printedTextIsCapped() {
        val long = "70 - 110 " + "<5 ".repeat(40)
        assertEquals(ReferenceParser.MAX_PRINTED, (read(long) as ReferenceOutcome.Ambiguous).printed.length)
    }
}
