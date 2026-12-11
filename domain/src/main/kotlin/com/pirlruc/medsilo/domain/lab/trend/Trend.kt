package com.pirlruc.medsilo.domain.lab.trend

import com.pirlruc.medsilo.domain.lab.Analyte
import com.pirlruc.medsilo.domain.lab.Comparator
import com.pirlruc.medsilo.domain.lab.LabFlag
import com.pirlruc.medsilo.domain.lab.ReferenceRange
import java.math.BigDecimal

/** One stored result of one analyte as the database returns it: value, unit and range exactly as confirmed. */
data class TrendRow(
    val id: String,
    val recordId: String,
    val epochDay: Long,
    val comparator: Comparator,
    val value: BigDecimal,
    val unit: String,
    val reference: ReferenceRange?,
)

/** Why a result is listed under the chart instead of on it. */
enum class UnplottedReason {
    UNIT_NOT_IN_CATALOGUE,
    VALUE_NOT_CONVERTIBLE,
}

/**
 * A result on the chart. [value] is in the analyte's canonical unit, rounded once to the analyte's scale; [reference]
 * has its bounds converted for display only and keeps the printed text. [flag] is decided on the raw row (own unit, own
 * printed range) and never on converted numbers. [printedValue] and [printedUnit] are what the report said.
 */
data class TrendPoint(
    val resultId: String,
    val recordId: String,
    val epochDay: Long,
    val comparator: Comparator,
    val value: BigDecimal,
    val reference: ReferenceRange?,
    val flag: LabFlag?,
    val printedValue: BigDecimal,
    val printedUnit: String,
)

/** A result that cannot be drawn; it is listed with its printed value and unit, never guessed and never dropped. */
data class UnplottedResult(
    val resultId: String,
    val recordId: String,
    val epochDay: Long,
    val comparator: Comparator,
    val printedValue: BigDecimal,
    val printedUnit: String,
    val reference: ReferenceRange?,
    val reason: UnplottedReason,
)

/** Every result of [analyte]: [points] oldest first, [unplotted] in the same order. */
data class Trend(val analyte: Analyte, val points: List<TrendPoint>, val unplotted: List<UnplottedResult>)
