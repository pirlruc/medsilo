package com.pirlruc.medsilo.domain.lab.parse

import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import java.math.BigDecimal
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DecimalParserTest {
    private fun value(
        text: String,
        countUnit: Boolean = false,
        plausible: ClosedRange<BigDecimal>? = null,
    ) = DecimalParser.parse(text, countUnit, plausible)

    @Test
    fun portugueseAndPlainFormats() {
        assertEquals(BigDecimal("5.4"), value("5,4")?.value)
        assertEquals(BigDecimal("5.4"), value("5.4")?.value)
        assertEquals(BigDecimal("5.40"), value("5.40")?.value)
        assertEquals(BigDecimal("1234.56"), value("1.234,56")?.value)
        assertEquals(BigDecimal("1234.56"), value("1,234.56")?.value)
        assertEquals(BigDecimal("1.234"), value("1,234")?.value)
        assertEquals(BigDecimal("1234567"), value("1,234,567")?.value)
        assertEquals(BigDecimal("1234567"), value("1.234.567")?.value)
        assertEquals(BigDecimal("1234.567"), value("1234.567")?.value)
        assertEquals(BigDecimal("12.3456"), value("12.3456")?.value)
        assertEquals(BigDecimal("1234567"), value("1234567")?.value)
        assertEquals(BigDecimal("-5.5"), value("-5,5")?.value)
        assertEquals(BigDecimal("3"), value("+3")?.value)
        assertEquals(BigDecimal("0.123456789"), value("0,123456789")?.value)
        assertTrue(value("5,4")!!.notes.isEmpty())
    }

    @Test
    fun ambiguousThousandsAreFlaggedAndResolvedByContext() {
        val plain = value("250.000")!!
        assertEquals(BigDecimal("250.000"), plain.value)
        assertEquals(setOf(RowNote.AMBIGUOUS_SEPARATOR), plain.notes)
        assertEquals(BigDecimal("250000"), value("250.000", countUnit = true)?.value)
        assertEquals(BigDecimal("6500"), value("6.500", countUnit = true)?.value)
        val range = BigDecimal("1")..BigDecimal("2000")
        assertEquals(BigDecimal("250.000"), value("250.000", plausible = range)?.value)
        val high = BigDecimal("1000")..BigDecimal("1000000")
        assertEquals(BigDecimal("250000"), value("250.000", plausible = high)?.value)
        assertEquals(BigDecimal("1.015"), value("1.015", plausible = BigDecimal("1.000")..BigDecimal("1.060"))?.value)
    }

    @Test
    fun ocrDamageIsRepairedAndFlagged() {
        val repaired = value("1O,5")!!
        assertEquals(BigDecimal("10.5"), repaired.value)
        assertEquals(setOf(RowNote.OCR_DIGIT_REPAIRED), repaired.notes)
        assertEquals(BigDecimal("5.40"), value("5.4O")?.value)
        assertEquals(BigDecimal("15"), value("l5")?.value)
        assertEquals(BigDecimal("50"), value("5o")?.value)
        assertEquals(BigDecimal("51"), value("5I")?.value)
        assertEquals(BigDecimal("51"), value("5l")?.value)
        assertEquals(BigDecimal("11"), value("|1")?.value)
        assertNull(value("Ol"))
        assertNull(value("abc"))
    }

    @Test
    fun hostileOrMalformedTextIsRejected() {
        val bad =
            listOf(
                "", ",", ".", "-", "+", ",5", ".5", "5.", "5,", "1,2E3", "1E+999999999", "1e5", "1234567890123456", "1,2,3",
                "1.5.5", "1.234,56,7", "12.34.56,7", "0,1234567890", "1 000", "<0,5", "5%", "0x10", "١٢٣", "--5", "5-5",
                "1".repeat(41), "1234.56,7", "1234567890123456,5", "1.234,5678901234", "1234.567.890", "1.2345.678",
            )
        for (text in bad) assertNull(value(text), text)
    }

    @Test
    fun anyPlainNumberRoundTrips() = runBlocking {
        checkAll(300, Arb.int(0, 999_999_999), Arb.int(1, 99)) { whole, frac ->
            val text = "$whole,${frac.toString().padStart(2, '0')}"
            assertEquals(BigDecimal("$whole.${frac.toString().padStart(2, '0')}"), value(text)?.value)
            assertEquals(BigDecimal("$whole.${frac.toString().padStart(2, '0')}"), value(text.replace(',', '.'))?.value)
        }
    }

    @Test
    fun anyTextIsTotalAndBounded() = runBlocking {
        checkAll(500, Arb.string(0..60)) { text ->
            val parsed = value(text, countUnit = text.length % 2 == 0)
            if (parsed != null) {
                assertTrue(parsed.value.scale() <= 9, text)
                assertTrue(parsed.value.precision() - parsed.value.scale() <= 15, text)
            }
        }
    }
}
