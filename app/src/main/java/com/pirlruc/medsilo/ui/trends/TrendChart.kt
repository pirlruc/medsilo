package com.pirlruc.medsilo.ui.trends

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.pirlruc.medsilo.domain.chart.ChartBand
import com.pirlruc.medsilo.domain.chart.ChartLayout
import com.pirlruc.medsilo.domain.chart.ChartLayouts
import com.pirlruc.medsilo.domain.chart.ChartModel
import com.pirlruc.medsilo.domain.chart.ChartPoint
import com.pirlruc.medsilo.domain.chart.ChartSeries
import com.pirlruc.medsilo.domain.chart.PointMark
import com.pirlruc.medsilo.ui.records.currentLocale

private const val MAX_X_TICKS = 4
private const val MAX_Y_TICKS = 5
private const val BAND_ALPHA = 0.14f
private const val BAR_ALPHA = 0.22f

/** Colours of one chart, read from the theme so dark mode keeps the 3:1 contrast of markers (ANDROID-A11Y-001). */
private class ChartColors(val series: List<Color>, val band: Color, val bar: Color, val grid: Color, val label: Color, val ring: Color)

/** Pixel mapping of a [ChartLayout] inside the plot rectangle. */
private class Plot(val layout: ChartLayout, val left: Float, val top: Float, val width: Float, val height: Float) {
    val bottom: Float get() = top + height
    val right: Float get() = left + width

    fun x(value: Double): Float = left + ((value - layout.xMin) / (layout.xMax - layout.xMin)).toFloat() * width

    fun y(value: Double): Float = top + (1f - ((value - layout.yMin) / (layout.yMax - layout.yMin)).toFloat()) * height

    fun at(point: ChartPoint): Offset = Offset(x(point.x), y(point.y))
}

/**
 * A chart painted with Compose [Canvas]: no animation and no background work, so screenshots are deterministic.
 * Geometry comes from `:domain` ([ChartLayouts]); this only paints it. The canvas is one accessibility node whose
 * [description] summarises the data; the table under it is the per-point text alternative (WCAG 1.1.1).
 */
@Composable
fun TrendChart(spec: ChartSpec, description: String, tag: String, modifier: Modifier = Modifier) {
    val locale = currentLocale()
    val layout = remember(spec.model, locale) {
        val span = ChartLayouts.of(spec.model, MAX_X_TICKS, MAX_Y_TICKS) { _, _ -> "" }.let { it.xMax - it.xMin }
        ChartLayouts.of(spec.model, MAX_X_TICKS, MAX_Y_TICKS, ChartText.labeler(locale, span))
    }
    val scheme = MaterialTheme.colorScheme
    val colors = ChartColors(
        series = listOf(scheme.primary, scheme.secondary),
        band = scheme.primary.copy(alpha = BAND_ALPHA),
        bar = scheme.primary.copy(alpha = BAR_ALPHA),
        grid = scheme.outlineVariant,
        label = scheme.onSurfaceVariant,
        ring = scheme.onSurface,
    )
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelSmall.copy(color = colors.label)
    Canvas(
        modifier.fillMaxWidth().height(220.dp).testTag(tag).semantics { contentDescription = description },
    ) {
        val plot = Plot(layout, 52.dp.toPx(), 8.dp.toPx(), size.width - 64.dp.toPx(), size.height - 36.dp.toPx())
        axes(plot, colors, measurer, style)
        band(spec.model, plot, colors)
        spec.model.series.forEachIndexed { index, series ->
            val color = colors.series[index % colors.series.size]
            if (spec.connect) lines(series, plot, color)
            markers(series, plot, color, square = index > 0)
        }
        spec.model.series.flatMap { it.points }.firstOrNull { it.key == spec.selectedKey }?.let { point ->
            drawCircle(colors.ring, radius = 9.dp.toPx(), center = plot.at(point), style = Stroke(2.dp.toPx()))
        }
    }
}

private fun DrawScope.axes(plot: Plot, colors: ChartColors, measurer: TextMeasurer, style: TextStyle) {
    plot.layout.yTicks.forEach { tick ->
        val y = plot.y(tick.value)
        drawLine(colors.grid, Offset(plot.left, y), Offset(plot.right, y), strokeWidth = 1.dp.toPx())
        val text = measurer.measure(tick.label, style)
        drawText(text, topLeft = Offset(plot.left - text.size.width - 6.dp.toPx(), y - text.size.height / 2f))
    }
    plot.layout.xTicks.forEach { tick ->
        val x = plot.x(tick.value)
        drawLine(colors.grid, Offset(x, plot.bottom), Offset(x, plot.bottom + 4.dp.toPx()), strokeWidth = 1.dp.toPx())
        val text = measurer.measure(tick.label, style)
        val left = (x - text.size.width / 2f).coerceIn(0f, size.width - text.size.width)
        drawText(text, topLeft = Offset(left, plot.bottom + 6.dp.toPx()))
    }
    drawLine(colors.label, Offset(plot.left, plot.bottom), Offset(plot.right, plot.bottom), strokeWidth = 1.dp.toPx())
}

/** The reference: one band when it is fixed or every per-report bar is the same, else one bar per report. */
private fun DrawScope.band(model: ChartModel, plot: Plot, colors: ChartColors) {
    when (val band = model.continuousBand() ?: model.band) {
        is ChartBand.Fixed -> {
            val top = band.high?.let(plot::y) ?: plot.top
            val bottom = band.low?.let(plot::y) ?: plot.bottom
            drawRect(colors.band, Offset(plot.left, top), Size(plot.width, bottom - top))
        }
        is ChartBand.PerPoint -> band.bars.forEach { bar ->
            val half = 4.dp.toPx()
            val top = bar.high?.let(plot::y) ?: plot.top
            val bottom = bar.low?.let(plot::y) ?: plot.bottom
            drawRect(colors.bar, Offset(plot.x(bar.x) - half, top), Size(half * 2, bottom - top))
        }
        ChartBand.None -> Unit
    }
}

/** Segments in time order: solid between exact values, dashed when either end is a `<` or `>` value. */
private fun DrawScope.lines(series: ChartSeries, plot: Plot, color: Color) {
    val dash = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))
    series.points.zipWithNext().forEach { (a, b) ->
        val dashed = a.mark != PointMark.EXACT || b.mark != PointMark.EXACT
        drawLine(color, plot.at(a), plot.at(b), strokeWidth = 2.dp.toPx(), pathEffect = if (dashed) dash else null)
    }
}

/**
 * Plain markers go out in one `drawPoints` call, so a 90-day sensor window stays cheap. A point outside its own range
 * is a diamond; a `<` or `>` value is hollow with an arrow towards where it can lie. Shape and text, never colour alone.
 */
private fun DrawScope.markers(series: ChartSeries, plot: Plot, color: Color, square: Boolean) {
    val (plain, special) = series.points.partition { it.mark == PointMark.EXACT && it.outsidePrinted != true }
    drawPoints(
        plain.map(plot::at),
        PointMode.Points,
        color,
        strokeWidth = 8.dp.toPx(),
        cap = if (square) StrokeCap.Square else StrokeCap.Round,
    )
    special.forEach { point -> marker(point, plot.at(point), color) }
}

private fun DrawScope.marker(point: ChartPoint, at: Offset, color: Color) {
    val hollow = point.mark != PointMark.EXACT
    val style = if (hollow) Stroke(2.dp.toPx()) else Fill
    if (point.outsidePrinted == true) {
        val r = 6.dp.toPx()
        val diamond = Path().apply {
            moveTo(at.x, at.y - r)
            lineTo(at.x + r, at.y)
            lineTo(at.x, at.y + r)
            lineTo(at.x - r, at.y)
            close()
        }
        drawPath(diamond, color, style = style)
    } else {
        drawCircle(color, radius = 4.5.dp.toPx(), center = at, style = style)
    }
    if (hollow) arrow(at, if (point.mark == PointMark.BELOW_LIMIT) 1f else -1f, color)
}

/** A short arrow from the marker; [direction] 1 points down (`<`), -1 up (`>`). */
private fun DrawScope.arrow(at: Offset, direction: Float, color: Color) {
    val start = Offset(at.x, at.y + direction * 7.dp.toPx())
    val end = Offset(at.x, at.y + direction * 15.dp.toPx())
    val head = 3.dp.toPx()
    drawLine(color, start, end, strokeWidth = 2.dp.toPx())
    drawLine(color, end, Offset(end.x - head, end.y - direction * head), strokeWidth = 2.dp.toPx())
    drawLine(color, end, Offset(end.x + head, end.y - direction * head), strokeWidth = 2.dp.toPx())
}
