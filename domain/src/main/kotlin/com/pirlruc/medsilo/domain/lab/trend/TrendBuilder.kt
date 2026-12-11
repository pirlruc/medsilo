package com.pirlruc.medsilo.domain.lab.trend

import com.pirlruc.medsilo.domain.lab.Analyte
import com.pirlruc.medsilo.domain.lab.AnalyteCatalogue
import com.pirlruc.medsilo.domain.lab.LabFlag
import com.pirlruc.medsilo.domain.lab.ReferenceRange
import com.pirlruc.medsilo.domain.lab.UnitDef
import java.math.BigDecimal

/** Turns stored rows into a chart-ready [Trend]. Nothing is stored: every converted value is derived on read. */
object TrendBuilder {
    private const val MAX_SCALE = 30

    /** The trend of [analyte] over [rows]. Ordered by day, then input order. Total: a row that cannot be converted is listed as unplotted. */
    fun build(catalogue: AnalyteCatalogue, analyte: Analyte, rows: List<TrendRow>): Trend {
        val known = catalogue.byId(analyte.id) != null
        val points = mutableListOf<TrendPoint>()
        val unplotted = mutableListOf<UnplottedResult>()
        for (row in rows.sortedBy { it.epochDay }) {
            val unit = if (known) catalogue.unitOf(analyte, row.unit) else null
            val reason = unplottedReason(row, unit)
            if (reason != null) {
                unplotted += UnplottedResult(
                    row.id,
                    row.recordId,
                    row.epochDay,
                    row.comparator,
                    row.value,
                    row.unit,
                    row.reference,
                    reason,
                )
            } else if (unit != null) {
                points += point(catalogue, analyte, unit, row)
            }
        }
        return Trend(analyte, points, unplotted)
    }

    private fun unplottedReason(row: TrendRow, unit: UnitDef?): UnplottedReason? = when {
        unit == null -> UnplottedReason.UNIT_NOT_IN_CATALOGUE
        !convertible(row.value) -> UnplottedReason.VALUE_NOT_CONVERTIBLE
        else -> null
    }

    private fun convertible(value: BigDecimal): Boolean = value.scale() in -MAX_SCALE..MAX_SCALE

    private fun point(catalogue: AnalyteCatalogue, analyte: Analyte, unit: UnitDef, row: TrendRow): TrendPoint = TrendPoint(
        resultId = row.id,
        recordId = row.recordId,
        epochDay = row.epochDay,
        comparator = row.comparator,
        value = catalogue.canonical(analyte, unit, row.value),
        reference = row.reference?.let { convertRange(catalogue, analyte, unit, it) },
        flag = LabFlag.of(row.value, row.comparator, row.reference),
        printedValue = row.value,
        printedUnit = row.unit,
    )

    /** The range with bounds in the canonical unit, or null when a bound cannot be converted. The printed text is kept. */
    private fun convertRange(catalogue: AnalyteCatalogue, analyte: Analyte, unit: UnitDef, range: ReferenceRange): ReferenceRange? {
        val bounds = listOfNotNull(range.low, range.high)
        if (!bounds.all(::convertible)) return null
        return range.copy(
            low = range.low?.let { catalogue.canonical(analyte, unit, it) },
            high = range.high?.let { catalogue.canonical(analyte, unit, it) },
        )
    }
}
