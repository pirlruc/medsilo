package com.pirlruc.medsilo.ui.trends

import com.pirlruc.medsilo.data.TrendableAnalyte
import com.pirlruc.medsilo.domain.lab.AnalyteCatalogue
import com.pirlruc.medsilo.domain.lab.Comparator
import com.pirlruc.medsilo.domain.lab.ReferenceRange
import com.pirlruc.medsilo.domain.lab.trend.Trend
import com.pirlruc.medsilo.domain.lab.trend.TrendBuilder
import com.pirlruc.medsilo.domain.lab.trend.TrendRow
import java.math.BigDecimal
import java.time.LocalDate

/** Synthetic trends built through the real [TrendBuilder], so the screens see what the repository would give. */
internal object TrendSamples {
    val catalogue = AnalyteCatalogue.default
    val glucose = catalogue.byId("glucose")!!
    val cholesterol = catalogue.byId("cholesterol_total")!!
    val DAY: Long = LocalDate.of(2026, 3, 4).toEpochDay()

    fun range(low: String?, high: String?, printed: String = listOfNotNull(low, high).joinToString(" - ")) = ReferenceRange(low?.let(::BigDecimal), high?.let(::BigDecimal), false, false, printed)

    fun row(
        id: String,
        day: Long,
        value: String,
        unit: String = "mg/dL",
        comparator: Comparator = Comparator.NONE,
        reference: ReferenceRange? = range("70", "100"),
    ) = TrendRow(id, "rec-$id", day, comparator, BigDecimal(value), unit, reference)

    fun trend(vararg rows: TrendRow): Trend = TrendBuilder.build(catalogue, glucose, rows.toList())

    /** One result. */
    val single = trend(row("p1", DAY, "92"))

    /** Same printed range on every report: the band is continuous. Includes one value above it. */
    val sameRange = trend(row("p1", DAY - 300, "88"), row("p2", DAY - 200, "97"), row("p3", DAY - 100, "112"), row("p4", DAY, "95"))

    /** Each report printed its own range, one without any, one in mmol/L. */
    val differingRanges = trend(
        row("p1", DAY - 60, "85", reference = range("70", "100")),
        row("p2", DAY - 40, "5.4", unit = "mmol/L", reference = range("3.9", "5.6")),
        row("p3", DAY - 20, "102", reference = range("74", "106")),
        row("p4", DAY, "90", reference = null),
    )

    /** A `<` value and a `>` value between exact ones: dashed segments and hollow markers. */
    val comparators = trend(
        row("p1", DAY - 30, "90"),
        row("p2", DAY - 20, "40", comparator = Comparator.LT),
        row("p3", DAY - 10, "400", comparator = Comparator.GT),
        row("p4", DAY, "93"),
    )

    /** Two drawable results and two listed under the chart. */
    val unplotted = trend(row("p1", DAY - 10, "90"), row("u1", DAY - 5, "1.1", unit = "g/L"), row("u2", DAY - 2, "7", unit = ""), row("p2", DAY, "94"))

    /** Nothing drawable at all. */
    val onlyUnplotted = trend(row("u1", DAY, "1.1", unit = "g/L"))

    val list = listOf(TrendableAnalyte(glucose, 4, DAY), TrendableAnalyte(cholesterol, 2, DAY - 30))
}
