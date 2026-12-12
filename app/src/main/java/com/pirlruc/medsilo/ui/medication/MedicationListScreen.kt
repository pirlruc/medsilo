package com.pirlruc.medsilo.ui.medication

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.NotificationsNone
import androidx.compose.material.icons.filled.Today
import androidx.compose.material3.Card
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.domain.medication.Medication
import com.pirlruc.medsilo.ui.records.ErrorState
import com.pirlruc.medsilo.ui.records.Load
import com.pirlruc.medsilo.ui.records.LoadingState
import com.pirlruc.medsilo.ui.records.MessageState
import com.pirlruc.medsilo.ui.records.RecordsTopBar
import com.pirlruc.medsilo.ui.records.TouchTarget
import com.pirlruc.medsilo.ui.reminders.ReminderTags

/** Active and archived medicines, the way to Today, and Add. */
@Composable
fun MedicationListScreen(state: MedicationListUiState, onRetry: () -> Unit, navigation: MedicationListNavigation) {
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize().testTag(MedicationTags.LIST),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item { RecordsTopBar(stringResource(R.string.med_title), navigation.back) }
            when (state) {
                MedicationListUiState.Closed -> item { MessageState(stringResource(R.string.med_closed), MedicationTags.CLOSED) }
                is MedicationListUiState.Open -> open(state.medications, onRetry, navigation)
            }
        }
        if (state is MedicationListUiState.Open) {
            ExtendedFloatingActionButton(
                onClick = navigation.add,
                icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                text = { Text(stringResource(R.string.med_add)) },
                modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp).testTag(MedicationTags.ADD),
            )
        }
    }
}

private fun LazyListScope.open(medications: Load<List<Medication>>, onRetry: () -> Unit, navigation: MedicationListNavigation) {
    item {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedButton(onClick = navigation.today, modifier = Modifier.heightIn(min = TouchTarget).testTag(MedicationTags.TODAY_OPEN)) {
                Icon(Icons.Filled.Today, contentDescription = null)
                Text(stringResource(R.string.med_today), modifier = Modifier.padding(start = 8.dp))
            }
            OutlinedButton(onClick = navigation.reminders, modifier = Modifier.heightIn(min = TouchTarget).testTag(ReminderTags.OPEN)) {
                Icon(Icons.Filled.NotificationsNone, contentDescription = null)
                Text(stringResource(R.string.rem_settings_open), modifier = Modifier.padding(start = 8.dp))
            }
        }
    }
    when (medications) {
        Load.Loading -> item { LoadingState() }
        Load.Failed -> item { ErrorState(stringResource(R.string.med_load_failed), onRetry) }
        is Load.Ready -> ready(medications.value, navigation.open)
    }
    item { MedicationDisclaimer() }
}

private fun LazyListScope.ready(medications: List<Medication>, onOpen: (String) -> Unit) {
    if (medications.isEmpty()) {
        item { MessageState(stringResource(R.string.med_empty), MedicationTags.EMPTY) }
        return
    }
    val (archived, active) = medications.partition { it.archived }
    if (active.isNotEmpty()) {
        item { SectionTitle(stringResource(R.string.med_active)) }
        items(active, key = { it.id }) { MedicationRow(it, onOpen) }
    }
    if (archived.isNotEmpty()) {
        item { SectionTitle(stringResource(R.string.med_archived)) }
        items(archived, key = { it.id }) { MedicationRow(it, onOpen) }
    }
}

@Composable
private fun MedicationRow(medication: Medication, onOpen: (String) -> Unit) {
    Card(
        Modifier.fillMaxWidth().heightIn(min = TouchTarget).clickable { onOpen(medication.id) }.testTag(MedicationTags.row(medication.id)),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(medication.label, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val detail = if (medication.asNeeded) {
                stringResource(R.string.med_as_needed)
            } else {
                stringResource(R.string.med_unit_line, medication.doseUnitsText)
            }
            Text(detail, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
