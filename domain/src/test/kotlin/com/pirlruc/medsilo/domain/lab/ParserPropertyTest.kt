package com.pirlruc.medsilo.domain.lab

import com.pirlruc.medsilo.domain.lab.parse.OcrBox
import com.pirlruc.medsilo.domain.lab.parse.OcrDocument
import com.pirlruc.medsilo.domain.lab.parse.OcrLine
import com.pirlruc.medsilo.domain.lab.parse.OcrPage
import io.kotest.property.Arb
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import java.math.BigDecimal
import java.util.Random
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Test

/** Properties of APP-PARSE-001 for the report parser (KT-TEST-004). */
class ParserPropertyTest {
    private val catalogue = AnalyteCatalogue.default
    private val analytes = catalogue.analytes

    private class Case(
        val analyte: Analyte,
        val unit: UnitDef,
        val comparator: Comparator,
        val valueText: String,
        val value: BigDecimal,
        val refText: String,
        val low: BigDecimal?,
        val high: BigDecimal?,
        val spaced: Boolean,
    )

    private fun valueText(
        analyte: Analyte,
        whole: Int,
        frac: Int,
        style: Int,
    ): Pair<String, BigDecimal> {
        val f = frac.toString().padStart(2, '0')
        val plain = whole.toString()
        return when {
            style == 0 -> plain to BigDecimal(plain)
            style == 1 -> "$plain,$f" to BigDecimal("$plain.$f")
            style == 2 -> "$plain.$f" to BigDecimal("$plain.$f")
            style == 3 && whole >= 1000 -> (plain.reversed().chunked(3).joinToString(".").reversed() + ",$f") to BigDecimal("$plain.$f")
            style == 4 && whole >= 1000 && analyte.countLike -> (plain.dropLast(3) + " " + plain.takeLast(3)) to BigDecimal(plain)
            else -> "$plain,$f" to BigDecimal("$plain.$f")
        }
    }

    private fun refText(
        kind: Int,
        lo: Int,
        hi: Int,
    ): Triple<String, BigDecimal?, BigDecimal?> {
        val l = BigDecimal(lo)
        val h = BigDecimal(hi)
        return when (kind) {
            0 -> Triple("$lo - $hi", l, h)
            1 -> Triple("[$lo - $hi]", l, h)
            2 -> Triple("$lo a $hi", l, h)
            3 -> Triple("< $hi", null, h)
            4 -> Triple(">= $lo", l, null)
            else -> Triple("($lo-$hi)", l, h)
        }
    }

    private fun sectionLine(case: Case): String? = when (case.analyte.group) {
        AnalyteGroup.HEMATOLOGY -> "HEMOGRAMA"
        AnalyteGroup.URINE -> "URINA TIPO II"
        else -> null
    }

    private fun renderSingleLine(case: Case): String {
        val value = if (case.spaced) "${case.comparator.symbol} ${case.valueText}" else case.comparator.symbol + case.valueText
        return listOf(case.analyte.namePt, value.trim(), case.unit.symbol, case.refText).filter { it.isNotEmpty() }.joinToString(" ")
    }

    private fun renderBoxes(
        cases: List<Case>,
        seed: Long,
    ): OcrDocument {
        val lines = ArrayList<OcrLine>()
        for ((row, case) in cases.withIndex()) {
            val top = 100 * row + 100
            val value = case.comparator.symbol + case.valueText
            sectionLine(case)?.let { lines += OcrLine(it, OcrBox(10, top - 60, 250, top - 35)) }
            val cells = listOf(case.analyte.namePt, value, case.unit.symbol, case.refText)
            cells.forEachIndexed { col, text ->
                if (text.isNotEmpty()) lines += OcrLine(text, OcrBox(10 + 300 * col, top + col % 2, 250 + 300 * col, top + 30 - col % 2))
            }
        }
        lines.shuffle(Random(seed))
        return OcrDocument(listOf(OcrPage(2000, 2000, lines)))
    }

    private val cases: Arb<Case> = Arb.long().map { seed -> makeCase(seed, Random(seed).nextInt(analytes.size)) }

    private fun makeCase(
        seed: Long,
        index: Int,
    ): Case {
        val r = Random(seed)
        val analyte = analytes[index]
        val unit = analyte.units[r.nextInt(analyte.units.size)]
        val whole = if (r.nextBoolean()) r.nextInt(100_000) + 1 else r.nextInt(200) + 1
        val (text, value) = valueText(analyte, whole, r.nextInt(99) + 1, r.nextInt(5))
        val lo = r.nextInt(5000)
        val (ref, low, high) = refText(r.nextInt(6), lo, lo + r.nextInt(5000) + 1)
        return Case(analyte, unit, Comparator.entries[r.nextInt(Comparator.entries.size)], text, value, ref, low, high, r.nextBoolean())
    }

    private fun assertRecovered(
        case: Case,
        row: com.pirlruc.medsilo.domain.lab.parse.ParsedRow,
    ) {
        val label = "${case.analyte.id} ${case.valueText} ${case.unit.symbol} ${case.refText}"
        assertEquals(case.analyte.id, row.analyteId, label)
        assertEquals(case.value, row.value, label)
        assertEquals(case.comparator, row.comparator, label)
        assertEquals(case.unit.symbol, row.unit, label)
        val reference = row.reference
        assertNotNull(reference, label)
        assertEquals(case.low?.toInt(), reference!!.low?.toInt(), label)
        assertEquals(case.high?.toInt(), reference.high?.toInt(), label)
    }

    @Test
    fun everyNameInTheTableIsExactWithItsSectionSoTheGeneratorsAreSound() {
        for (a in analytes) assertEquals(a.id, (catalogue.match(a.namePt, a.group) as? MatchResult.Exact)?.analyte?.id, a.namePt)
    }

    @Test
    fun singleLineLayoutsAreRecoveredExactly() = runBlocking {
        checkAll(1500, cases) { case ->
            val report = LabFixtures.parse(LabFixtures.doc(listOfNotNull(sectionLine(case), renderSingleLine(case))))
            assertRecovered(case, report.rows.single())
        }
    }

    @Test
    fun columnLayoutsWithShuffledBoxesAreRecoveredExactly() = runBlocking {
        checkAll(300, Arb.list(cases, 1..4), Arb.long()) { batch, seed ->
            val report = LabFixtures.parse(renderBoxes(batch, seed))
            assertEquals(batch.size, report.rows.size)
            for ((row, case) in batch.withIndex()) assertRecovered(case, report.rows[row])
        }
    }

    private val fragments =
        listOf(
            "Glicose", "95", "mg/dL", "<", ">=", "70", "-", "110", "1E5", "x10^3/µL", "Leucócitos", "(", "]", "%", "250", "000", ".", ",",
            "HEMOGRAMA", "URINA", "Resultado", "Unidade", "colheita", "12/03/2024", "Hemoglobina", "A1c", "inferior", "a", "|", "O", "l",
            "1.234,56", "6.500", "‮", "\u0000", "Neutrófilos", "mmol/mol", "µg/dL",
        )

    @Test
    fun parsingAnyTextNeverThrowsAndStaysInsideTheLimits() = runBlocking {
        val line = Arb.list(Arb.element(fragments), 0..14).map { it.joinToString(" ") }
        val noise = Arb.string(0..120)
        checkAll(1500, Arb.list(Arb.long(), 0..12), Arb.long()) { seeds, seed ->
            val random = Random(seed)
            val rows = seeds.map { s -> if (Random(s).nextInt(4) == 0) noise.sample(io.kotest.property.RandomSource.seeded(s)).value else line.sample(io.kotest.property.RandomSource.seeded(s)).value }
            val boxed = random.nextBoolean()
            val doc =
                OcrDocument(
                    listOf(
                        OcrPage(
                            100,
                            100,
                            rows.mapIndexed { i, text -> OcrLine(text, if (boxed) OcrBox(random.nextInt(100), random.nextInt(100) + i, random.nextInt(100), random.nextInt(100)) else null) },
                        ),
                    ),
                )
            ParseInvariants.check(doc, LabFixtures.parse(doc))
        }
    }

    @Test
    fun clusteringDoesNotDependOnTheOrderOfBoxedLines() = runBlocking {
        val base = LabFixtures.columns()
        val expected = LabFixtures.parse(base).rows.map { listOf(it.analyteId, it.value, it.unit) }
        checkAll(100, Arb.long()) { seed ->
            val shuffled = base.pages[0].lines.toMutableList().also { it.shuffle(Random(seed)) }
            val report = LabFixtures.parse(OcrDocument(listOf(base.pages[0].copy(lines = shuffled))))
            assertEquals(expected, report.rows.map { listOf(it.analyteId, it.value, it.unit) })
        }
    }
}
