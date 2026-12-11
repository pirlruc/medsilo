package com.pirlruc.medsilo.ui.trends

import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.domain.lab.Comparator
import com.pirlruc.medsilo.domain.lab.trend.UnplottedReason
import com.pirlruc.medsilo.ui.records.lab.LabText
import java.math.BigDecimal
import java.util.Locale

/**
 * Stable `testTag` ids of the trend screens (CUI-A11Y-001). They carry catalogue ids and result UUIDs, never a name or
 * a value.
 */
object TrendsTags {
    const val LIST = "trends_list"
    const val SEARCH = "trends_search"
    const val EMPTY = "trends_empty"
    const val NO_MATCHES = "trends_no_matches"
    const val CLOSED = "trends_closed"
    const val DETAIL = "trend_detail"
    const val CHART = "trend_chart"
    const val MISSING = "trend_missing"
    const val UNPLOTTED = "trend_unplotted"
    const val DISCLAIMER = "trend_disclaimer"

    fun analyte(analyteId: String): String = "trends_analyte_$analyteId"

    fun row(resultId: String): String = "trend_row_$resultId"

    fun unplotted(resultId: String): String = "trend_unplotted_$resultId"

    /** The "See trend" link of a record's lab row, by catalogue id. */
    fun link(analyteId: String): String = "lab_trend_$analyteId"
}

/** Text of the trend screens (APP-I18N-001). Pure, so every branch is tested. */
object TrendText {
    /** "< 5 mg/dL": the comparator as printed, the number, and the unit. */
    fun value(comparator: Comparator, value: BigDecimal, unit: String, locale: Locale): String {
        val prefix = if (comparator == Comparator.NONE) "" else LabText.comparator(comparator) + " "
        return listOf(prefix + ChartText.number(value, locale), unit).filter { it.isNotBlank() }.joinToString(" ")
    }

    fun reason(reason: UnplottedReason): Int = when (reason) {
        UnplottedReason.UNIT_NOT_IN_CATALOGUE -> R.string.trend_unplotted_unit
        UnplottedReason.VALUE_NOT_CONVERTIBLE -> R.string.trend_unplotted_value
    }
}
