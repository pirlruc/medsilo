package com.pirlruc.medsilo.ui.trends

import com.pirlruc.medsilo.domain.chart.ChartAxis
import com.pirlruc.medsilo.domain.chart.ChartModel
import com.pirlruc.medsilo.domain.chart.TickLabeler
import java.math.BigDecimal
import java.text.DecimalFormatSymbols
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * What one chart draws. [connect] joins consecutive markers of a series (lab trends, blood pressure, weight); glucose
 * is a scatter. [selectedKey] rings the marker of the selected table row.
 */
data class ChartSpec(val model: ChartModel, val connect: Boolean, val selectedKey: String? = null)

/** Axis and number text for the charts (APP-I18N-001). Pure, so every branch is tested. */
object ChartText {
    /** Spans longer than this many days label the x axis by month and year instead of day and month. */
    private const val SHORT_SPAN_DAYS = 120.0

    /** [value] as plain digits with the decimal separator of [locale]; trailing zeros of a fraction are dropped. */
    fun number(value: BigDecimal, locale: Locale): String {
        val plain = value.stripTrailingZeros().let { if (it.scale() < 0) it.setScale(0) else it }.toPlainString()
        return plain.replace('.', DecimalFormatSymbols.getInstance(locale).decimalSeparator)
    }

    /** A tick value, which is a layout double, as text; non-finite values give an empty label. */
    fun tick(value: Double, locale: Locale): String = if (value.isFinite()) number(BigDecimal.valueOf(value), locale) else ""

    /** A localised [TickLabeler]: day and month for short spans, month and year for long ones. */
    fun labeler(locale: Locale, spanDays: Double): TickLabeler {
        val pattern = if (spanDays <= SHORT_SPAN_DAYS) "d MMM" else "MMM yyyy"
        val dates = DateTimeFormatter.ofPattern(pattern, locale)
        return TickLabeler { axis, value ->
            when (axis) {
                ChartAxis.X -> dates.format(LocalDate.ofEpochDay(Math.floorDiv(value.toLong(), 1L)))
                ChartAxis.Y -> tick(value, locale)
            }
        }
    }
}
