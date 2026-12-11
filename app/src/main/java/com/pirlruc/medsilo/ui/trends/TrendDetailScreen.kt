package com.pirlruc.medsilo.ui.trends

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.domain.chart.ChartBand
import com.pirlruc.medsilo.domain.chart.ChartModel
import com.pirlruc.medsilo.domain.chart.TrendCharts
import com.pirlruc.medsilo.domain.lab.Comparator
import com.pirlruc.medsilo.domain.lab.LabFlag
import com.pirlruc.medsilo.domain.lab.trend.Trend
import com.pirlruc.medsilo.domain.lab.trend.TrendPoint
import com.pirlruc.medsilo.domain.lab.trend.UnplottedResult
import com.pirlruc.medsilo.ui.records.ErrorState
import com.pirlruc.medsilo.ui.records.LoadingState
import com.pirlruc.medsilo.ui.records.MessageState
import com.pirlruc.medsilo.ui.records.RecordsText
import com.pirlruc.medsilo.ui.records.RecordsTopBar
import com.pirlruc.medsilo.ui.records.TouchTarget
import com.pirlruc.medsilo.ui.records.currentLocale
import com.pirlruc.medsilo.ui.records.lab.LabText

/**
 * One analyte over time: the chart, its legend, the table that is the chart's text alternative, the results that could
 * not be drawn, and the disclaimer. Every printed range is drawn per report; nothing is interpolated or interpreted.
 */
@Composable
fun TrendDetailScreen(state: TrendDetailUiState, onEvent: (TrendDetailEvent) -> Unit, onBack: () -> Unit) {
    val title = (state as? TrendDetailUiState.Ready)?.let { LabText.name(it.trend.analyte, currentLocale()) }
    LazyColumn(
        Modifier.fillMaxSize().testTag(TrendsTags.DETAIL),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item { RecordsTopBar(title ?: stringResource(R.string.trend_title), onBack) }
        when (state) {
            TrendDetailUiState.Loading -> item { LoadingState() }
            TrendDetailUiState.Failed -> item { ErrorState(stringResource(R.string.trend_load_failed)) { onEvent(TrendDetailEvent.Retry) } }
            TrendDetailUiState.Missing -> item { MessageState(stringResource(R.string.trend_missing), TrendsTags.MISSING) }
            TrendDetailUiState.Closed -> item { MessageState(stringResource(R.string.readings_closed), TrendsTags.CLOSED) }
            is TrendDetailUiState.Ready -> ready(state, onEvent)
        }
    }
}

private fun LazyListScope.ready(state: TrendDetailUiState.Ready, onEvent: (TrendDetailEvent) -> Unit) {
    val trend = state.trend
    item {
        Text(
            stringResource(R.string.trend_unit, trend.analyte.canonicalUnit),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (trend.points.isNotEmpty()) {
        item { ChartBlock(trend, state.selectedId) }
        item { Heading(stringResource(R.string.trend_table)) }
        items(trend.points.asReversed(), key = { it.resultId }) { point ->
            PointRow(point, trend.analyte.canonicalUnit, point.resultId == state.selectedId) {
                onEvent(TrendDetailEvent.Select(point.resultId))
            }
            HorizontalDivider()
        }
    }
    if (trend.unplotted.isNotEmpty()) {
        item {
            Heading(pluralStringResource(R.plurals.trend_unplotted, trend.unplotted.size, trend.unplotted.size), TrendsTags.UNPLOTTED)
        }
        items(trend.unplotted, key = { it.resultId }) { UnplottedRow(it) }
    }
    item {
        Text(
            stringResource(R.string.lab_disclaimer),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(top = 8.dp).testTag(TrendsTags.DISCLAIMER),
        )
    }
}

@Composable
private fun Heading(text: String, tag: String? = null) {
    val modifier = Modifier.padding(top = 8.dp).semantics { heading() }
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = if (tag == null) modifier else modifier.testTag(tag))
}

@Composable
private fun ChartBlock(trend: Trend, selectedId: String?) {
    val locale = currentLocale()
    val model = TrendCharts.model(trend)
    val first = trend.points.first()
    val last = trend.points.last()
    val latest = TrendText.value(last.comparator, last.value, trend.analyte.canonicalUnit, locale)
    val description = pluralStringResource(
        R.plurals.trend_chart_summary,
        trend.points.size,
        LabText.name(trend.analyte, locale),
        trend.points.size,
        RecordsText.day(first.epochDay, locale),
        RecordsText.day(last.epochDay, locale),
        latest,
    )
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        TrendChart(ChartSpec(model, connect = true, selectedKey = selectedId), description, TrendsTags.CHART)
        Legend(
            listOfNotNull(
                R.string.trend_axis_date,
                bandLegend(model),
                R.string.trend_legend_diamond.takeIf { trend.points.any { it.flag.outside() } },
                R.string.trend_legend_hollow.takeIf { trend.points.any { it.comparator != Comparator.NONE } },
            ),
        )
    }
}

/** Legend lines, each a plain sentence: shapes are named in words so the legend never relies on colour. */
@Composable
internal fun Legend(lines: List<Int>) {
    Column {
        lines.forEach { line ->
            Text(stringResource(line), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** One band when every report printed the same range, a bar per report otherwise, nothing without ranges. */
private fun bandLegend(model: ChartModel): Int? = when {
    model.band == ChartBand.None -> null
    model.continuousBand() != null -> R.string.trend_legend_band
    else -> R.string.trend_legend_bar
}

private fun LabFlag?.outside(): Boolean = this == LabFlag.BELOW_PRINTED_RANGE || this == LabFlag.ABOVE_PRINTED_RANGE

@Composable
private fun PointRow(point: TrendPoint, unit: String, selected: Boolean, onClick: () -> Unit) {
    val locale = currentLocale()
    val weight = if (selected) FontWeight.Bold else FontWeight.Normal
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = TouchTarget)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { this.selected = selected }
            .testTag(TrendsTags.row(point.resultId))
            .padding(vertical = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(RecordsText.day(point.epochDay, locale), fontWeight = weight, modifier = Modifier.weight(1f))
            Text(TrendText.value(point.comparator, point.value, unit, locale), fontWeight = weight)
        }
        if (point.printedUnit != unit) {
            Secondary(
                stringResource(R.string.trend_as_printed, TrendText.value(point.comparator, point.printedValue, point.printedUnit, locale)),
            )
        }
        val range = LabText.range(point.reference, locale)
        Secondary(if (range == null) stringResource(R.string.trend_no_range) else stringResource(R.string.lab_printed_range, range))
        point.flag?.takeIf { it.outside() }?.let { flag ->
            Text(
                stringResource(LabText.flag(flag)),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun Secondary(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun UnplottedRow(result: UnplottedResult) {
    val locale = currentLocale()
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.testTag(TrendsTags.unplotted(result.resultId))) {
        Row {
            Text(RecordsText.day(result.epochDay, locale), modifier = Modifier.weight(1f))
            Text(TrendText.value(result.comparator, result.printedValue, result.printedUnit, locale))
        }
        Secondary(stringResource(TrendText.reason(result.reason)))
    }
}
