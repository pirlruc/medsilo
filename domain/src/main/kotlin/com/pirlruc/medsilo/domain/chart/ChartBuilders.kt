package com.pirlruc.medsilo.domain.chart

import com.pirlruc.medsilo.domain.lab.AnalyteCatalogue
import com.pirlruc.medsilo.domain.lab.Comparator
import com.pirlruc.medsilo.domain.lab.LabFlag
import com.pirlruc.medsilo.domain.lab.trend.Trend
import com.pirlruc.medsilo.domain.reading.GlucoseDisplay
import com.pirlruc.medsilo.domain.reading.GlucoseRange
import com.pirlruc.medsilo.domain.reading.GlucoseUnit
import com.pirlruc.medsilo.domain.reading.Reading
import com.pirlruc.medsilo.domain.reading.ReadingKind
import java.math.BigDecimal

/** [ChartModel]s for the lab trend of one analyte. */
object TrendCharts {
    /** One series of the plotted points, with each report's own printed range as a bar centred on its point. */
    fun model(trend: Trend): ChartModel {
        val points = trend.points.map { p ->
            ChartPoint(
                x = p.epochDay.toDouble(),
                y = p.value.toDouble(),
                mark = markOf(p.comparator),
                outsidePrinted = when (p.flag) {
                    LabFlag.BELOW_PRINTED_RANGE, LabFlag.ABOVE_PRINTED_RANGE -> true
                    LabFlag.WITHIN_PRINTED_RANGE -> false
                    null -> null
                },
                key = p.resultId,
            )
        }
        val bars = trend.points.mapNotNull { p ->
            val ref = p.reference
            if (ref == null ||
                (ref.low == null && ref.high == null)
            ) {
                null
            } else {
                ChartBar(p.epochDay.toDouble(), ref.low?.toDouble(), ref.high?.toDouble())
            }
        }
        return ChartModel(listOf(ChartSeries(trend.analyte.id, points)), if (bars.isEmpty()) ChartBand.None else ChartBand.PerPoint(bars))
    }

    /** How the printed [comparator] draws: `<` and `<=` below the limit, `>` and `>=` above it. */
    fun markOf(comparator: Comparator): PointMark = when (comparator) {
        Comparator.NONE -> PointMark.EXACT
        Comparator.LT, Comparator.LE -> PointMark.BELOW_LIMIT
        Comparator.GT, Comparator.GE -> PointMark.ABOVE_LIMIT
    }
}

/** [ChartModel]s for glucose, blood pressure and weight readings. The x axis is local days, with the time of day as a fraction. */
object ReadingCharts {
    private const val SECONDS_PER_DAY = 86_400.0

    /**
     * Glucose in the display [unit], one series, with the display [range] as a fixed band. A marker is `outsidePrinted`
     * when its reading lies outside the range (the UI draws a diamond, never an alarm). Readings of other kinds or
     * unknown units are left out.
     */
    fun glucose(readings: List<Reading>, range: GlucoseRange, unit: GlucoseUnit, catalogue: AnalyteCatalogue): ChartModel {
        val bounds = GlucoseDisplay.boundsMgdl(range, catalogue)
        val points = ordered(readings, ReadingKind.GLUCOSE).mapNotNull { r ->
            val mgdl = GlucoseDisplay.mgdl(r, catalogue)
            val shown = mgdl?.let { GlucoseDisplay.toDisplay(it, unit, catalogue) }
            if (mgdl == null || shown == null) {
                null
            } else {
                ChartPoint(x(r), shown.toDouble(), PointMark.EXACT, bounds?.let { mgdl < it.first || mgdl > it.second }, r.id)
            }
        }
        val low = shownBound(range.low, range, unit, bounds?.first, catalogue)
        val high = shownBound(range.high, range, unit, bounds?.second, catalogue)
        val band = if (low == null || high == null) ChartBand.None else ChartBand.Fixed(low, high)
        return ChartModel(listOf(ChartSeries("glucose", points)), band)
    }

    /** A range end in the display [unit]: as entered when the range is in that unit, else converted from [mgdl]. */
    private fun shownBound(
        entered: BigDecimal,
        range: GlucoseRange,
        unit: GlucoseUnit,
        mgdl: BigDecimal?,
        catalogue: AnalyteCatalogue,
    ): Double? = if (range.unit == unit) entered.toDouble() else mgdl?.let { GlucoseDisplay.toDisplay(it, unit, catalogue)?.toDouble() }

    /** Systolic and diastolic as two series, no band. Readings without a diastolic value add a systolic marker only. */
    fun bloodPressure(readings: List<Reading>): ChartModel {
        val list = ordered(readings, ReadingKind.BLOOD_PRESSURE)
        val systolic = list.map { ChartPoint(x(it), it.value.toDouble(), PointMark.EXACT, null, it.id) }
        val diastolic = list.mapNotNull { r ->
            r.value2?.let { ChartPoint(x(r), it.toDouble(), PointMark.EXACT, null, r.id) }
        }
        return ChartModel(listOf(ChartSeries("systolic", systolic), ChartSeries("diastolic", diastolic)), ChartBand.None)
    }

    /** Weight in kilograms as one series, no band. */
    fun weight(readings: List<Reading>): ChartModel {
        val points = ordered(readings, ReadingKind.WEIGHT).map { ChartPoint(x(it), it.value.toDouble(), PointMark.EXACT, null, it.id) }
        return ChartModel(listOf(ChartSeries("weight", points)), ChartBand.None)
    }

    private fun ordered(readings: List<Reading>, kind: ReadingKind): List<Reading> =
        readings.filter { it.kind == kind }.sortedBy { it.measuredAt.epochSecond + it.zoneOffsetSec }

    private fun x(reading: Reading): Double = (reading.measuredAt.epochSecond + reading.zoneOffsetSec) / SECONDS_PER_DAY
}
