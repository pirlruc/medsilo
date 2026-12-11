package com.pirlruc.medsilo.domain.chart

/** How a point's printed value relates to its number: `<5` is [BELOW_LIMIT], `>5` is [ABOVE_LIMIT] (`<=` and `>=` map the same way). */
enum class PointMark {
    EXACT,
    BELOW_LIMIT,
    ABOVE_LIMIT,
}

/**
 * One marker. [x] counts days since 1970-01-01 in local time (fractional for a reading with a time of day) and [y] is
 * in the axis unit. [outsidePrinted] is true when the point lies outside its own reference, false inside, null when
 * that is not decidable or there is no reference. [key] ties the marker back to its table row.
 */
data class ChartPoint(val x: Double, val y: Double, val mark: PointMark, val outsidePrinted: Boolean?, val key: String)

/** A reference bar centred on [x] from [low] to [high]; a null end is open and is drawn to the plot edge. */
data class ChartBar(val x: Double, val low: Double?, val high: Double?)

/** The reference drawn behind the markers. */
sealed interface ChartBand {
    /** One bar per point that has a printed range; there is no band between reports. */
    data class PerPoint(val bars: List<ChartBar>) : ChartBand

    /** One band across the whole plot; a null end is open. */
    data class Fixed(val low: Double?, val high: Double?) : ChartBand

    /** No reference. */
    data object None : ChartBand
}

/** A named run of markers, drawn in order. */
data class ChartSeries(val id: String, val points: List<ChartPoint>)

/** Everything a chart paints, before any pixel is known. */
data class ChartModel(val series: List<ChartSeries>, val band: ChartBand) {
    /**
     * The single band to paint when every point of the model has a bar and all bars have the same range, so the
     * per-report bars read as one continuous band; null otherwise.
     */
    fun continuousBand(): ChartBand.Fixed? {
        val bars = (band as? ChartBand.PerPoint)?.bars ?: return null
        val first = bars.firstOrNull() ?: return null
        val same = bars.all { it.low == first.low && it.high == first.high }
        return if (same && bars.size == series.sumOf { it.points.size }) ChartBand.Fixed(first.low, first.high) else null
    }
}

/** An axis tick: the [value] it sits at and its text. */
data class AxisTick(val value: Double, val label: String)

/** Which axis a tick belongs to. */
enum class ChartAxis {
    X,
    Y,
}

/** Writes tick text. The UI supplies a localised one; tests supply a fake. */
fun interface TickLabeler {
    /** The text for [value] on [axis]; on [ChartAxis.X] the value is a whole day number. */
    fun label(axis: ChartAxis, value: Double): String
}

/** The plot domain and its ticks. Double is used for pixel geometry only; no stored or compared value passes through it. */
data class ChartLayout(
    val xMin: Double,
    val xMax: Double,
    val yMin: Double,
    val yMax: Double,
    val xTicks: List<AxisTick>,
    val yTicks: List<AxisTick>,
)
