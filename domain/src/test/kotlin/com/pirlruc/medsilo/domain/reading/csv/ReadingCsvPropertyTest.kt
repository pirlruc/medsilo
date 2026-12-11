package com.pirlruc.medsilo.domain.reading.csv

import com.pirlruc.medsilo.domain.reading.GlucoseUnit
import com.pirlruc.medsilo.domain.reading.ReadingDraft
import com.pirlruc.medsilo.domain.reading.ReadingKind
import com.pirlruc.medsilo.domain.reading.ReadingValidator
import io.kotest.property.Arb
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Properties of APP-PARSE-001 for the CSV reader (KT-TEST-004): round trips in every dialect, and totality. */
class ReadingCsvPropertyTest {
    private data class Sample(val local: LocalDateTime, val tenths: Int)

    private data class Dialect(
        val delimiter: Char,
        val comma: Boolean,
        val dateStyle: Int,
        val twelveHour: Boolean,
        val unitColumn: Boolean,
        val quoteAll: Boolean,
        val unit: GlucoseUnit,
    )

    private val now = Instant.parse("2027-06-01T00:00:00Z")

    private fun sample(
        seed: Int,
        unit: GlucoseUnit,
    ): Sample {
        val s = seed.toLong() and 0x7fffffff
        val local = LocalDateTime.of(2026, 1, 1, 0, 0).plusMinutes(s % MINUTES_IN_YEAR)
        val tenths = if (unit == GlucoseUnit.MG_DL) 200 + (s / 7 % 3800).toInt() else 20 + (s / 7 % 280).toInt()
        return Sample(local, tenths)
    }

    private fun valueText(
        tenths: Int,
        comma: Boolean,
    ): String {
        val whole = tenths / 10
        val frac = tenths % 10
        val mark = if (comma) "," else "."
        return if (frac == 0 && tenths % 20 == 0) "$whole" else "$whole$mark$frac"
    }

    private fun dateText(
        t: LocalDateTime,
        style: Int,
        twelve: Boolean,
    ): String {
        val d = "%02d".format(t.dayOfMonth)
        val m = "%02d".format(t.monthValue)
        val date =
            when (style) {
                0 -> "${t.year}-$m-$d"
                1 -> "$d/$m/${t.year}"
                2 -> "$m-$d-${t.year}"
                else -> "$d.$m.${t.year}"
            }
        val mm = "%02d".format(t.minute)
        val clock =
            if (twelve) "${if (t.hour % 12 == 0) 12 else t.hour % 12}:$mm ${if (t.hour < 12) "AM" else "PM"}" else "%02d:$mm".format(t.hour)
        return "$date $clock"
    }

    private fun render(
        samples: List<Sample>,
        k: Dialect,
    ): String {
        fun cell(text: String): String = if (k.quoteAll || text.contains(k.delimiter)) "\"$text\"" else text
        val unitHeader = if (k.unitColumn) "" else " (${k.unit.symbol})"
        val head = listOf("Date Time", "Glucose$unitHeader") + if (k.unitColumn) listOf("Unit") else emptyList()
        val lines = mutableListOf(head.joinToString(k.delimiter.toString()))
        for (s in samples) {
            val cells = listOf(dateText(s.local, k.dateStyle, k.twelveHour), valueText(s.tenths, k.comma)) + if (k.unitColumn) listOf(k.unit.symbol) else emptyList()
            lines += cells.joinToString(k.delimiter.toString()) { cell(it) }
        }
        return "SYNTHETIC-FIXTURE generated\n" + lines.joinToString("\n")
    }

    @Test
    fun roundTripsEveryDialect() = runBlocking {
        checkAll(Arb.list(Arb.int(), 1..25), Arb.int(0..2), Arb.int(0..3), Arb.boolean(), Arb.boolean(), Arb.boolean(), Arb.boolean(), Arb.boolean()) { seeds, delim, style, twelve, unitCol, quote, comma, mmol ->
            val unit = if (mmol) GlucoseUnit.MMOL_L else GlucoseUnit.MG_DL
            val delimiter = charArrayOf(',', ';', '\t')[delim]
            val evidence = Sample(LocalDateTime.of(2026, 3, 20, 9, 5), if (mmol) 55 else 1000)
            val samples = listOf(evidence) + seeds.map { sample(it, unit) }
            val result = ReadingCsvParser.parse(render(samples, Dialect(delimiter, comma, style, twelve, unitCol, quote, unit))) as CsvParseResult.Parsed
            assertEquals(emptySet<CsvNeed>(), result.needs)
            assertEquals(samples.size, result.rows.size + result.skippedTotal)
            assertEquals(0, result.skippedTotal)
            assertEquals(samples.map { it.local }, result.rows.map { it.local })
            assertEquals(samples.map { (it.tenths / 10.0).toBigDecimal().stripTrailingZeros().toPlainString() }, result.rows.map { it.value.toBigDecimal().stripTrailingZeros().toPlainString() })
            assertTrue(result.rows.all { it.unit == unit })
            for (row in result.rows) {
                val draft = ReadingDraft(ReadingKind.GLUCOSE, row.local.toInstant(ZoneOffset.UTC), 0, row.value, null, row.unit.symbol, row.context, row.sourceKeyBase)
                assertEquals(emptySet<Any>(), ReadingValidator.check(draft, now))
            }
        }
    }

    @Test
    fun neverThrowsOnArbitraryText() = runBlocking {
        checkAll(Arb.string(0..600), Arb.int(0..15)) { text, flags ->
            assertDoesNotThrow { ReadingCsvParser.parse(text, ReadingCsvFuzz.hints(flags)) }
        }
        checkAll(Arb.list(Arb.string(0..12), 0..40), Arb.int(0..15)) { parts, flags ->
            val text = "Date Time,Glucose mg/dL\n" + parts.joinToString("\n") { "2026-12-01 07:30,$it" }
            val result = ReadingCsvParser.parse(text, ReadingCsvFuzz.hints(flags))
            if (result is CsvParseResult.Parsed) assertTrue(result.rows.size + result.skippedTotal <= parts.size * 2 + 1)
        }
    }

    private companion object {
        const val MINUTES_IN_YEAR: Long = 525_600L
    }
}
