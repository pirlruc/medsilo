package com.pirlruc.medsilo.ui.records

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Medication
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.domain.record.MedicalRecord
import com.pirlruc.medsilo.domain.record.RecordDetails
import com.pirlruc.medsilo.domain.record.RecordType

/** Which range end the date picker is editing. */
private enum class RangeEnd { FROM, TO }

@Composable
fun RecordsListScreen(
    personName: String,
    state: RecordsListUiState,
    onEvent: (RecordsListEvent) -> Unit,
    onOpen: (String) -> Unit,
    onAdd: () -> Unit,
    onBack: () -> Unit,
    onSection: (RecordsRoute) -> Unit = {},
) {
    var picking by rememberSaveable { mutableStateOf<RangeEnd?>(null) }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize().testTag(RecordsTags.LIST),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item { RecordsTopBar(stringResource(R.string.records_title, personName), onBack) }
            item { Sections(onSection) }
            item { Filters(state, onEvent, onPick = { picking = it }) }
            content(state, onEvent, onOpen)
        }
        ExtendedFloatingActionButton(
            onClick = onAdd,
            icon = { Icon(Icons.Filled.Add, contentDescription = null) },
            text = { Text(stringResource(R.string.records_add)) },
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp).testTag(RecordsTags.ADD),
        )
    }
    picking?.let { end ->
        val query = state.query
        DayPickerDialog(
            epochDay = if (end == RangeEnd.FROM) query.fromEpochDay else query.toEpochDay,
            onPick = { day ->
                onEvent(if (end == RangeEnd.FROM) RecordsListEvent.SetFrom(day) else RecordsListEvent.SetTo(day))
                picking = null
            },
            onClear = {
                onEvent(if (end == RangeEnd.FROM) RecordsListEvent.SetFrom(null) else RecordsListEvent.SetTo(null))
                picking = null
            },
            onDismiss = { picking = null },
        )
    }
}

private fun LazyListScope.content(state: RecordsListUiState, onEvent: (RecordsListEvent) -> Unit, onOpen: (String) -> Unit) {
    when (val records = state.records) {
        Load.Loading -> item { LoadingState() }
        Load.Failed -> item { ErrorState(stringResource(R.string.records_load_failed)) { onEvent(RecordsListEvent.Retry) } }
        is Load.Ready -> if (records.value.isEmpty()) {
            item { EmptyList(state.filtering, onEvent) }
        } else {
            items(records.value, key = { it.id }) { record -> RecordRow(record) { onOpen(record.id) } }
        }
    }
}

/** Entry points to the person's lab trends, readings, medicines and appointments. */
@Composable
private fun Sections(onSection: (RecordsRoute) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SectionButton(stringResource(R.string.trends_title), Icons.AutoMirrored.Filled.ShowChart, RecordsTags.TRENDS) {
            onSection(RecordsRoute.Trends)
        }
        SectionButton(stringResource(R.string.readings_title), Icons.Filled.MonitorHeart, RecordsTags.READINGS) {
            onSection(RecordsRoute.Readings)
        }
        SectionButton(stringResource(R.string.med_title), Icons.Filled.Medication, RecordsTags.MEDICATIONS) {
            onSection(RecordsRoute.Medications)
        }
        SectionButton(stringResource(R.string.appt_title), Icons.Filled.Event, RecordsTags.APPOINTMENTS) {
            onSection(RecordsRoute.Appointments)
        }
    }
}

@Composable
private fun SectionButton(label: String, icon: ImageVector, tag: String, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = Modifier.heightIn(min = TouchTarget).testTag(tag)) {
        Icon(icon, contentDescription = null)
        Text(label, modifier = Modifier.padding(start = 8.dp))
    }
}

@Composable
private fun EmptyList(filtering: Boolean, onEvent: (RecordsListEvent) -> Unit) {
    if (filtering) {
        MessageState(stringResource(R.string.records_no_matches), RecordsTags.NO_MATCHES) {
            ClearFiltersButton(onEvent)
        }
    } else {
        MessageState(stringResource(R.string.records_empty), RecordsTags.EMPTY)
    }
}

@Composable
private fun ClearFiltersButton(onEvent: (RecordsListEvent) -> Unit) {
    TextButton(
        onClick = { onEvent(RecordsListEvent.ClearFilters) },
        modifier = Modifier.heightIn(min = TouchTarget).testTag(RecordsTags.CLEAR_FILTERS),
    ) { Text(stringResource(R.string.records_clear_filters)) }
}

@Composable
private fun Filters(state: RecordsListUiState, onEvent: (RecordsListEvent) -> Unit, onPick: (RangeEnd) -> Unit) {
    val query = state.query
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = query.text,
            onValueChange = { onEvent(RecordsListEvent.Search(it)) },
            label = { Text(stringResource(R.string.records_search)) },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag(RecordsTags.SEARCH),
        )
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RecordType.entries.forEach { type ->
                FilterChip(
                    selected = type in query.types,
                    onClick = { onEvent(RecordsListEvent.ToggleType(type)) },
                    label = { Text(stringResource(RecordsText.type(type))) },
                    modifier = Modifier.heightIn(min = TouchTarget).testTag(RecordsTags.typeChip(type)),
                )
            }
        }
        if (state.tags.isNotEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                state.tags.forEachIndexed { index, tag ->
                    FilterChip(
                        selected = tag in query.tags,
                        onClick = { onEvent(RecordsListEvent.ToggleTag(tag)) },
                        label = { Text(tag) },
                        modifier = Modifier.heightIn(min = TouchTarget).testTag(RecordsTags.tagChip(index)),
                    )
                }
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val any = stringResource(R.string.records_any_date)
            DayButton(stringResource(R.string.records_from), query.fromEpochDay, any, RecordsTags.FROM, { onPick(RangeEnd.FROM) })
            DayButton(stringResource(R.string.records_to), query.toEpochDay, any, RecordsTags.TO, { onPick(RangeEnd.TO) })
        }
        if (state.filtering) ClearFiltersButton(onEvent)
    }
}

@Composable
private fun RecordRow(record: MedicalRecord, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().heightIn(min = TouchTarget).clickable(onClick = onClick).testTag(RecordsTags.row(record.id))) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                record.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                stringResource(R.string.record_type_date, stringResource(RecordsText.type(record.type)), dateText(record)),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            record.provider?.let { Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            RowFooter(record)
        }
    }
}

@Composable
private fun RowFooter(record: MedicalRecord) {
    if (record.tags.isEmpty() && record.attachments.isEmpty()) return
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (record.attachments.isNotEmpty()) {
            Icon(Icons.Filled.AttachFile, contentDescription = stringResource(R.string.record_files_count, record.attachments.size))
            Text(record.attachments.size.toString(), style = MaterialTheme.typography.labelLarge)
        }
        if (record.tags.isNotEmpty()) {
            Text(
                record.tags.joinToString(" · "),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** The record's day, or "first – last" for a sick leave with an end day. */
@Composable
internal fun dateText(record: MedicalRecord): String {
    val locale = currentLocale()
    val start = RecordsText.day(record.dateEpochDay, locale)
    val end = (record.details as? RecordDetails.SickLeave)?.endEpochDay ?: return start
    return stringResource(R.string.record_date_range, start, RecordsText.day(end, locale))
}
