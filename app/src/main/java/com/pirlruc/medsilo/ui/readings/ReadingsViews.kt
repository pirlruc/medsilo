package com.pirlruc.medsilo.ui.readings

import com.pirlruc.medsilo.data.GlucoseSetting
import com.pirlruc.medsilo.data.ReadingWindow
import com.pirlruc.medsilo.domain.chart.ChartModel
import com.pirlruc.medsilo.domain.chart.ReadingCharts
import com.pirlruc.medsilo.domain.lab.AnalyteCatalogue
import com.pirlruc.medsilo.domain.reading.DailySummary
import com.pirlruc.medsilo.domain.reading.GlucoseStats
import com.pirlruc.medsilo.domain.reading.GlucoseStatsCalculator
import com.pirlruc.medsilo.domain.reading.Reading
import com.pirlruc.medsilo.domain.reading.ReadingKind
import java.time.Instant
import java.time.ZoneId

/** One local day of readings, newest first; [summary] is set for glucose. */
data class DayGroup(val epochDay: Long, val readings: List<Reading>, val summary: DailySummary?)

/**
 * What the readings screen shows for one window: the chart, glucose statistics, and the readings by day, newest day
 * first. [truncated] means the window held more readings than were read.
 */
data class ReadingsView(
    val kind: ReadingKind,
    val count: Int,
    val truncated: Boolean,
    val chart: ChartModel,
    val stats: GlucoseStats?,
    val days: List<DayGroup>,
)

/** The window a readings screen shows: the last [days] calendar days including today, in the device zone. */
data class WindowBounds(val fromMs: Long, val toMs: Long)

/** Builds [ReadingsView]s. Pure, so it runs off the main thread and is tested without Android. */
object ReadingsViews {
    /** The window choices, in days. There is no "all time": the query stays bounded. */
    val WINDOWS: List<Int> = listOf(7, 14, 30, 90)

    /** The default window. */
    const val DEFAULT_DAYS: Int = 30

    /** Midnight [days] - 1 days before today, to midnight tomorrow, in [zone]. */
    fun bounds(days: Int, now: Instant, zone: ZoneId): WindowBounds {
        val today = now.atZone(zone).toLocalDate()
        val from = today.minusDays(days.toLong() - 1).atStartOfDay(zone).toInstant().toEpochMilli()
        val to = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        return WindowBounds(from, to)
    }

    fun of(
        kind: ReadingKind,
        window: ReadingWindow,
        setting: GlucoseSetting,
        catalogue: AnalyteCatalogue = AnalyteCatalogue.default,
    ): ReadingsView {
        val readings = window.readings.filter { it.kind == kind }
        val chart = when (kind) {
            ReadingKind.GLUCOSE -> ReadingCharts.glucose(readings, setting.range, setting.displayUnit, catalogue)
            ReadingKind.BLOOD_PRESSURE -> ReadingCharts.bloodPressure(readings)
            ReadingKind.WEIGHT -> ReadingCharts.weight(readings)
        }
        val glucose = kind == ReadingKind.GLUCOSE
        val summaries = if (glucose) GlucoseStatsCalculator.daily(readings, catalogue).associateBy { it.epochDay } else emptyMap()
        val days = readings.groupBy(GlucoseStatsCalculator::localDay).toSortedMap(reverseOrder()).map { (day, list) ->
            DayGroup(day, list.sortedByDescending { it.measuredAt }, summaries[day])
        }
        return ReadingsView(
            kind = kind,
            count = readings.size,
            truncated = window.truncated,
            chart = chart,
            stats = if (glucose) GlucoseStatsCalculator.of(readings, setting.range, catalogue) else null,
            days = days,
        )
    }
}
