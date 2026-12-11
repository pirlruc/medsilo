package com.pirlruc.medsilo.ui.records.lab

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.domain.lab.LabFlag
import com.pirlruc.medsilo.domain.lab.LabResult
import com.pirlruc.medsilo.ui.records.TouchTarget
import com.pirlruc.medsilo.ui.records.currentLocale
import com.pirlruc.medsilo.ui.trends.TrendsTags

/**
 * The confirmed lab values of a record: name, value and unit, the lab's printed range, and where the value sits
 * against that printed range only. Neutral styling and no interpretation (Q12); the disclaimer closes the section.
 */
@Composable
fun LabResultsSection(rows: List<LabResult>, onEdit: () -> Unit, onTrend: (analyteId: String) -> Unit = {}) {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp).testTag(LabTags.RESULTS), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.lab_results), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            if (rows.isNotEmpty()) {
                TextButton(onClick = onEdit, modifier = Modifier.heightIn(min = TouchTarget).testTag(LabTags.EDIT_VALUES)) {
                    Icon(Icons.Filled.Edit, contentDescription = null)
                    Text(stringResource(R.string.lab_edit_values), modifier = Modifier.padding(start = 8.dp))
                }
            }
        }
        if (rows.isEmpty()) {
            Text(
                stringResource(R.string.lab_results_empty),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag(LabTags.RESULTS_EMPTY),
            )
        }
        rows.forEachIndexed { index, row ->
            if (index > 0) HorizontalDivider()
            ResultLine(index, row, onTrend)
        }
        Disclaimer()
    }
}

@Composable
private fun ResultLine(index: Int, row: LabResult, onTrend: (String) -> Unit) {
    val locale = currentLocale()
    // One merged node, so a screen reader reads the row as a single line.
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.testTag(LabTags.result(index))) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(LabText.name(row, locale), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text(LabText.value(row, locale), style = MaterialTheme.typography.bodyLarge)
        }
        LabText.range(row.reference, locale)?.let { range ->
            Text(
                stringResource(R.string.lab_printed_range, range),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        LabFlag.of(row)?.takeIf { it != LabFlag.WITHIN_PRINTED_RANGE }?.let { flag ->
            Text(
                stringResource(LabText.flag(flag)),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
    row.analyteId?.let { analyteId ->
        TextButton(onClick = { onTrend(analyteId) }, modifier = Modifier.heightIn(min = TouchTarget).testTag(TrendsTags.link(analyteId))) {
            Icon(Icons.AutoMirrored.Filled.ShowChart, contentDescription = null)
            Text(stringResource(R.string.lab_see_trend), modifier = Modifier.padding(start = 8.dp))
        }
    }
}
