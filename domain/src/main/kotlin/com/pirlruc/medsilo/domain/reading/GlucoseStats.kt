package com.pirlruc.medsilo.domain.reading

import com.pirlruc.medsilo.domain.lab.AnalyteCatalogue
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Plain arithmetic over a set of glucose readings, in mg/dL. Means, minimum and maximum are rounded half up to two
 * places from values kept at four. [belowPct], [withinPct] and [abovePct] are shares of readings, not of time, each
 * rounded to one place, so they may not add to exactly 100. Nothing here is a target, a score or an estimate.
 */
data class GlucoseStats(
    val count: Int,
    val meanMgdl: BigDecimal?,
    val minMgdl: BigDecimal?,
    val maxMgdl: BigDecimal?,
    val below: Int,
    val within: Int,
    val above: Int,
    val belowPct: BigDecimal?,
    val withinPct: BigDecimal?,
    val abovePct: BigDecimal?,
)

/** One local calendar day of glucose readings, in mg/dL; [epochDay] is the day in the readings' own UTC offset. */
data class DailySummary(val epochDay: Long, val count: Int, val meanMgdl: BigDecimal, val minMgdl: BigDecimal, val maxMgdl: BigDecimal)

/** Count, mean, minimum, maximum and the share of readings below, within and above a display range. Total. */
object GlucoseStatsCalculator {
    private const val CALC_SCALE = 4
    private const val STAT_SCALE = 2
    private const val PCT_SCALE = 1
    private const val SECONDS_PER_DAY = 86_400L
    private val HUNDRED = BigDecimal(100)

    /** The statistics of the glucose readings in [readings] against [range]; readings of other kinds or unknown units are ignored. */
    fun of(readings: List<Reading>, range: GlucoseRange, catalogue: AnalyteCatalogue): GlucoseStats {
        val values = readings.mapNotNull { GlucoseDisplay.mgdl(it, catalogue, CALC_SCALE) }
        val bounds = GlucoseDisplay.boundsMgdl(range, catalogue)
        if (values.isEmpty() || bounds == null) return GlucoseStats(0, null, null, null, 0, 0, 0, null, null, null)
        val below = values.count { it < bounds.first }
        val above = values.count { it > bounds.second }
        val within = values.size - below - above
        return GlucoseStats(
            count = values.size,
            meanMgdl = mean(values),
            minMgdl = values.min().setScale(STAT_SCALE, RoundingMode.HALF_UP),
            maxMgdl = values.max().setScale(STAT_SCALE, RoundingMode.HALF_UP),
            below = below,
            within = within,
            above = above,
            belowPct = share(below, values.size),
            withinPct = share(within, values.size),
            abovePct = share(above, values.size),
        )
    }

    /** One summary per local day that has a glucose reading, oldest day first. */
    fun daily(readings: List<Reading>, catalogue: AnalyteCatalogue): List<DailySummary> {
        val byDay = readings.mapNotNull { reading ->
            GlucoseDisplay.mgdl(reading, catalogue, CALC_SCALE)?.let { localDay(reading) to it }
        }.groupBy({ it.first }, { it.second })
        return byDay.toSortedMap().map { (day, values) ->
            DailySummary(
                day,
                values.size,
                mean(values),
                values.min().setScale(STAT_SCALE, RoundingMode.HALF_UP),
                values.max().setScale(STAT_SCALE, RoundingMode.HALF_UP),
            )
        }
    }

    /** The local calendar day of [reading]: its instant shifted by the offset in force then. */
    fun localDay(reading: Reading): Long = Math.floorDiv(reading.measuredAt.epochSecond + reading.zoneOffsetSec, SECONDS_PER_DAY)

    private fun mean(values: List<BigDecimal>): BigDecimal =
        values.fold(BigDecimal.ZERO, BigDecimal::add).divide(BigDecimal(values.size), STAT_SCALE, RoundingMode.HALF_UP)

    private fun share(part: Int, total: Int): BigDecimal =
        BigDecimal(part).multiply(HUNDRED).divide(BigDecimal(total), PCT_SCALE, RoundingMode.HALF_UP)
}
