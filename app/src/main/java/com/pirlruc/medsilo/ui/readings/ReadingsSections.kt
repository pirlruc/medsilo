package com.pirlruc.medsilo.ui.readings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.data.GlucoseSetting
import com.pirlruc.medsilo.data.ImportBatch
import com.pirlruc.medsilo.domain.chart.ChartBand
import com.pirlruc.medsilo.domain.reading.GlucoseStats
import com.pirlruc.medsilo.domain.reading.GlucoseUnit
import com.pirlruc.medsilo.domain.reading.Reading
import com.pirlruc.medsilo.domain.reading.ReadingKind
import com.pirlruc.medsilo.domain.reading.ReadingSource
import com.pirlruc.medsilo.ui.records.RecordsText
import com.pirlruc.medsilo.ui.records.TouchTarget
import com.pirlruc.medsilo.ui.records.currentLocale
import com.pirlruc.medsilo.ui.trends.ChartSpec
import com.pirlruc.medsilo.ui.trends.Legend
import com.pirlruc.medsilo.ui.trends.TrendChart
import java.time.Instant
import java.time.ZoneId

@Composable
internal fun SectionTitle(text: String, tag: String? = null) {
    val modifier = Modifier.padding(top = 8.dp).semantics { heading() }
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = if (tag == null) modifier else modifier.testTag(tag))
}

@Composable
internal fun ChartCard(view: ReadingsView, setting: GlucoseSetting, onEvent: (ReadingsEvent) -> Unit) {
    val locale = currentLocale()
    val glucose = view.kind == ReadingKind.GLUCOSE
    val range = ReadingsText.range(setting.range, setting.displayUnit, locale)
    val summary = pluralStringResource(
        R.plurals.readings_chart_summary,
        view.count,
        stringResource(ReadingsText.kind(view.kind)),
        view.count,
        RecordsText.day(view.days.last().epochDay, locale),
        RecordsText.day(view.days.first().epochDay, locale),
    )
    val description = if (glucose) summary + " " + stringResource(R.string.readings_range_shown, range) else summary
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val outside = view.chart.series.any { s -> s.points.any { it.outsidePrinted == true } }
            TrendChart(ChartSpec(view.chart, connect = !glucose), description, ReadingsTags.CHART)
            Legend(
                listOfNotNull(
                    R.string.readings_legend_pressure.takeIf { view.kind == ReadingKind.BLOOD_PRESSURE },
                    R.string.readings_legend_band.takeIf { view.chart.band != ChartBand.None },
                    R.string.readings_legend_diamond.takeIf { glucose && outside },
                ),
            )
            if (glucose) RangeLine(range, onEvent)
        }
    }
}

@Composable
private fun RangeLine(range: String, onEvent: (ReadingsEvent) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(R.string.readings_range_line, range),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f).testTag(ReadingsTags.RANGE),
        )
        IconButton(onClick = { onEvent(ReadingsEvent.OpenInfo) }, modifier = Modifier.testTag(ReadingsTags.RANGE_INFO)) {
            Icon(Icons.Filled.Info, contentDescription = stringResource(R.string.readings_info_title))
        }
    }
}

/** Count, mean, minimum, maximum, and the share of readings against the range shown. No target, score or estimate. */
@Composable
internal fun StatsCard(stats: GlucoseStats, setting: GlucoseSetting) {
    val locale = currentLocale()
    val unit = setting.displayUnit
    Card(Modifier.fillMaxWidth().testTag(ReadingsTags.STATS)) {
        Column(Modifier.padding(16.dp).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.readings_stats_title), style = MaterialTheme.typography.titleMedium)
            Text(pluralStringResource(R.plurals.readings_count, stats.count, stats.count))
            stats.meanMgdl?.let { Text(stringResource(R.string.readings_mean, ReadingsText.glucose(it, unit, locale))) }
            stats.minMgdl?.let { Text(stringResource(R.string.readings_min, ReadingsText.glucose(it, unit, locale))) }
            stats.maxMgdl?.let { Text(stringResource(R.string.readings_max, ReadingsText.glucose(it, unit, locale))) }
            Text(
                stringResource(R.string.readings_share_title),
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(top = 4.dp),
            )
            Text(stringResource(R.string.readings_share_below, ReadingsText.percent(stats.belowPct, locale), stats.below))
            Text(stringResource(R.string.readings_share_within, ReadingsText.percent(stats.withinPct, locale), stats.within))
            Text(stringResource(R.string.readings_share_above, ReadingsText.percent(stats.abovePct, locale), stats.above))
            Text(
                stringResource(R.string.readings_share_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** A day of readings. For glucose it is the daily summary and opens the day's readings; for the others a heading. */
@Composable
internal fun DayHeader(group: DayGroup, kind: ReadingKind, unit: GlucoseUnit, open: Boolean, onEvent: (ReadingsEvent) -> Unit) {
    val locale = currentLocale()
    val day = RecordsText.day(group.epochDay, locale)
    val summary = group.summary
    if (kind != ReadingKind.GLUCOSE || summary == null) {
        SectionTitle(day, ReadingsTags.day(group.epochDay))
        return
    }
    val state = stringResource(if (open) R.string.readings_day_open else R.string.readings_day_closed)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = TouchTarget)
            .clickable(role = Role.Button) { onEvent(ReadingsEvent.ToggleDay(group.epochDay)) }
            .semantics(mergeDescendants = true) { stateDescription = state }
            .testTag(ReadingsTags.day(group.epochDay))
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(day, fontWeight = FontWeight.SemiBold)
            Text(
                pluralStringResource(
                    R.plurals.readings_day_summary,
                    summary.count,
                    summary.count,
                    ReadingsText.glucose(summary.meanMgdl, unit, locale),
                    ReadingsText.glucose(summary.minMgdl, unit, locale),
                    ReadingsText.glucose(summary.maxMgdl, unit, locale),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Icon(if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, contentDescription = null)
    }
}

/** One reading: time, value, meal context and source. Only readings entered by hand can be edited. */
@Composable
internal fun ReadingRow(
    reading: Reading,
    unit: GlucoseUnit,
    enabled: Boolean,
    onEvent: (ReadingsEvent) -> Unit,
    navigation: ReadingsNavigation,
) {
    val locale = currentLocale()
    Row(
        Modifier.fillMaxWidth().heightIn(min = TouchTarget).testTag(ReadingsTags.reading(reading.id)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
            Row {
                Text(ReadingsText.time(reading.measuredAt, reading.zoneOffsetSec, locale), modifier = Modifier.weight(1f))
                Text(ReadingsText.value(reading, unit, locale), fontWeight = FontWeight.SemiBold)
            }
            val details = listOfNotNull(
                stringResource(ReadingsText.source(reading.source)),
                reading.context?.let { stringResource(ReadingsText.context(it)) },
                ReadingsText.entered(reading, locale).takeIf { ReadingsText.convertedFrom(reading, unit) }
                    ?.let { stringResource(R.string.readings_as_entered, it) },
            )
            Text(
                details.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (reading.source == ReadingSource.MANUAL) {
            IconButton(
                onClick = { navigation.edit(reading.kind, reading.id) },
                enabled = enabled,
                modifier = Modifier.testTag(ReadingsTags.edit(reading.id)),
            ) {
                Icon(Icons.Filled.Edit, contentDescription = stringResource(R.string.readings_edit))
            }
        }
        IconButton(
            onClick = { onEvent(ReadingsEvent.AskDelete(reading.id)) },
            enabled = enabled,
            modifier = Modifier.testTag(ReadingsTags.delete(reading.id)),
        ) {
            Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.readings_delete))
        }
    }
}

/** One recent import that still has rows, with Undo. */
@Composable
internal fun ImportRow(batch: ImportBatch, enabled: Boolean, onEvent: (ReadingsEvent) -> Unit) {
    val locale = currentLocale()
    val day = { at: Instant -> ReadingsText.date(at, ZoneId.systemDefault(), locale) }
    Card(Modifier.fillMaxWidth().testTag(ReadingsTags.batch(batch.batchId))) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                Text(
                    stringResource(
                        R.string.readings_import_source,
                        stringResource(ReadingsText.source(batch.source)),
                        stringResource(ReadingsText.kind(batch.kind)),
                    ),
                    fontWeight = FontWeight.SemiBold,
                )
                Text(pluralStringResource(R.plurals.readings_import_rows, batch.rows, batch.rows, day(batch.from), day(batch.to)))
                Text(
                    stringResource(R.string.readings_imported_on, day(batch.importedAt)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(
                onClick = { onEvent(ReadingsEvent.AskUndo(batch.batchId, batch.rows)) },
                enabled = enabled,
                modifier = Modifier.heightIn(min = TouchTarget).testTag(ReadingsTags.undo(batch.batchId)),
            ) { Text(stringResource(R.string.readings_undo)) }
        }
    }
}

/** The display unit and range, in-window. It is a display setting, never a target. */
@Composable
internal fun SettingsPanel(form: SettingsForm, onEvent: (ReadingsEvent) -> Unit) {
    Card(Modifier.fillMaxWidth().testTag(ReadingsTags.PANEL)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.readings_display_settings), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.readings_settings_unit), style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlucoseUnit.entries.forEach { unit ->
                    FilterChip(
                        selected = unit == form.unit,
                        onClick = { onEvent(ReadingsEvent.SetUnit(unit)) },
                        enabled = !form.saving,
                        label = { Text(unit.symbol) },
                        modifier = Modifier.heightIn(min = TouchTarget).testTag(ReadingsTags.unit(unit)),
                    )
                }
            }
            RangeField(form.low, stringResource(R.string.readings_settings_low, form.unit.symbol), ReadingsTags.PANEL_LOW, form) {
                onEvent(ReadingsEvent.SetLow(it))
            }
            RangeField(form.high, stringResource(R.string.readings_settings_high, form.unit.symbol), ReadingsTags.PANEL_HIGH, form) {
                onEvent(ReadingsEvent.SetHigh(it))
            }
            if (form.invalid) {
                Text(
                    stringResource(R.string.readings_settings_invalid),
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag(ReadingsTags.PANEL_INVALID),
                )
            }
            Text(stringResource(R.string.readings_settings_note), style = MaterialTheme.typography.bodySmall)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(
                    onClick = { onEvent(ReadingsEvent.ClosePanel) },
                    enabled = !form.saving,
                    modifier = Modifier.testTag(ReadingsTags.PANEL_CANCEL),
                ) {
                    Text(stringResource(R.string.action_cancel))
                }
                Button(
                    onClick = { onEvent(ReadingsEvent.SaveSettings) },
                    enabled = !form.saving,
                    modifier = Modifier.testTag(ReadingsTags.PANEL_SAVE),
                ) {
                    Text(stringResource(R.string.action_save))
                }
            }
        }
    }
}

@Composable
private fun RangeField(value: String, label: String, tag: String, form: SettingsForm, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        enabled = !form.saving,
        isError = form.invalid,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier.fillMaxWidth().testTag(tag),
    )
}
