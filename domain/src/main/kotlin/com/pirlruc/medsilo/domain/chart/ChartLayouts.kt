package com.pirlruc.medsilo.domain.chart

import java.math.BigDecimal
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/**
 * Plot domain and ticks from a [ChartModel], with no pixel in sight. The y domain spans every point and every finite
 * bar or band end, padded 8 per cent; the x domain is padded 4 per cent. A single x or y value widens the domain by one
 * step (one day on x). Non-finite numbers are ignored. Total.
 */
object ChartLayouts {
    private const val Y_PAD = 0.08
    private const val X_PAD = 0.04
    private const val MAX_TICK_INDEX = 1e15
    private val NICE_MANTISSAS = listOf(1L, 2L, 5L, 10L)

    /** The layout of [model] with at most [maxXTicks] date ticks and [maxYTicks] value ticks, texts from [labeler]. */
    fun of(model: ChartModel, maxXTicks: Int, maxYTicks: Int, labeler: TickLabeler): ChartLayout {
        val xs = xValues(model)
        val ys = yValues(model)
        val (xMin, xMax) = domain(xs, X_PAD, 1.0)
        val (yMin, yMax) = domain(ys, Y_PAD, null)
        val xTicks = if (xs.isEmpty()) emptyList() else dayTicks(xMin, xMax, maxXTicks)
        return ChartLayout(
            xMin,
            xMax,
            yMin,
            yMax,
            xTicks.map { AxisTick(it.toDouble(), labeler.label(ChartAxis.X, it.toDouble())) },
            (if (ys.isEmpty()) emptyList() else valueTicks(yMin, yMax, maxYTicks)).map { AxisTick(it, labeler.label(ChartAxis.Y, it)) },
        )
    }

    private fun xValues(model: ChartModel): List<Double> {
        val bars = (model.band as? ChartBand.PerPoint)?.bars.orEmpty().map { it.x }
        return (model.series.flatMap { s -> s.points.map { it.x } } + bars).filter { it.isFinite() }
    }

    private fun yValues(model: ChartModel): List<Double> {
        val points = model.series.flatMap { s -> s.points.map { it.y } }
        val ends = when (val band = model.band) {
            is ChartBand.PerPoint -> band.bars.flatMap { listOf(it.low, it.high) }
            is ChartBand.Fixed -> listOf(band.low, band.high)
            ChartBand.None -> emptyList()
        }
        return (points + ends.filterNotNull()).filter { it.isFinite() }
    }

    /** The padded domain of [values]; a lone value widens by [fixedHalf], or by 8 per cent of it (1 at zero) when null. */
    private fun domain(values: List<Double>, pad: Double, fixedHalf: Double?): Pair<Double, Double> {
        if (values.isEmpty()) return 0.0 to 1.0
        val lo = values.min()
        val hi = values.max()
        if (hi > lo) {
            val margin = (hi - lo) * pad
            return lo - margin to hi + margin
        }
        val half = fixedHalf ?: if (lo == 0.0) 1.0 else abs(lo) * Y_PAD
        return lo - half to hi + half
    }

    private fun dayTicks(xMin: Double, xMax: Double, maxTicks: Int): List<Long> {
        val first = ceil(xMin).toLong()
        val last = floor(xMax).toLong()
        return if (last < first) emptyList() else TimeAxis.ticks(first, last, maxTicks)
    }

    /** Multiples of a 1, 2 or 5 times a power of ten step, at most [maxTicks] of them, inside [lo]..[hi]. */
    private fun valueTicks(lo: Double, hi: Double, maxTicks: Int): List<Double> {
        val raw = (hi - lo) / maxOf(1, maxTicks - 1)
        if (maxTicks < 1 || !raw.isFinite() || raw <= 0.0) return emptyList()
        val exponent = floor(log10(raw)).toInt()
        val scale = 10.0.pow(exponent)
        val mantissa = NICE_MANTISSAS.first { it >= raw / scale - 1e-9 }
        val step = mantissa * scale
        val first = ceil(lo / step - 1e-9)
        val last = floor(hi / step + 1e-9)
        if (abs(first) > MAX_TICK_INDEX || abs(last) > MAX_TICK_INDEX) return emptyList()
        return (first.toLong()..last.toLong()).map { BigDecimal.valueOf(it * mantissa).scaleByPowerOfTen(exponent).toDouble() }
    }
}
