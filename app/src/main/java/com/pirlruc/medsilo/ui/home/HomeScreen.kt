package com.pirlruc.medsilo.ui.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.calendar.CleanupReport
import com.pirlruc.medsilo.domain.person.PersonRecord
import com.pirlruc.medsilo.domain.person.PersonRegistry
import com.pirlruc.medsilo.ui.lock.SecureFlagPolicy

/** The error lines at the top of the people list. */
@Composable
private fun HomeErrors(state: HomeUiState) {
    val errors = listOf(
        state.switchFailed to R.string.lock_open_failed,
        state.deleteFailed to R.string.home_delete_failed,
        state.deleteNotFinished to R.string.home_delete_not_finished,
    )
    errors.filter { it.first }.forEach { Text(stringResource(it.second), color = MaterialTheme.colorScheme.error) }
    if (state.addFailed) Text(stringResource(R.string.home_add_failed), color = MaterialTheme.colorScheme.error)
}

/**
 * The people on this phone. [openedInstead] is set when unlock could not open the person whose records were showing and
 * opened [HomeUiState.activeId] instead: a notice then names the person who is open.
 */
@Composable
fun HomeScreen(
    state: HomeUiState,
    onEvent: (HomeEvent) -> Unit,
    onSelect: (String) -> Unit,
    onSettings: () -> Unit,
    openedInstead: Boolean = false,
) {
    var adding by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.home_title), style = MaterialTheme.typography.headlineSmall)
        Text(stringResource(R.string.home_subtitle), style = MaterialTheme.typography.bodyMedium)
        HomeErrors(state)
        // The calendar report and the notices scroll with the list, so people stay reachable at a large font size.
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            state.calendarReport?.let { report -> item { CalendarReportLines(report) } }
            if (openedInstead) {
                item {
                    val open = stringResource(R.string.home_open_person, activePersonName(state))
                    HomeNotice(listOf(stringResource(R.string.lock_open_failed), open), HomeTags.OPENED_INSTEAD)
                }
            }
            if (state.peopleUnreadable) {
                item { HomeNotice(listOf(stringResource(R.string.home_names_unreadable)), HomeTags.NAMES_UNREADABLE) }
            }
            items(state.people, key = { it.id }) { person ->
                PersonRow(
                    person = person,
                    available = person.id !in state.unavailable,
                    canDelete = !state.peopleUnreadable,
                    onSelect = { onSelect(person.id) },
                    onDelete = { deleting = person.id },
                )
            }
        }
        if (!state.peopleUnreadable) {
            Button(onClick = { adding = true }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.home_add_person))
            }
        }
        TextButton(onClick = onSettings, modifier = Modifier.fillMaxWidth().testTag("home_settings")) {
            Text(stringResource(R.string.home_settings))
        }
    }
    deleting?.let { id ->
        ConfirmDeleteDialog(
            onConfirm = {
                onEvent(HomeEvent.Delete(id))
                deleting = null
            },
            onDismiss = { deleting = null },
        )
    }
    if (adding) {
        AddPersonDialog(
            rejected = state.nameRejected,
            onAdd = { name ->
                onEvent(HomeEvent.Add(name))
                adding = false
            },
            onDismiss = {
                onEvent(HomeEvent.ClearErrors)
                adding = false
            },
        )
    }
}

/**
 * What the delete did to the person's calendar events, one line for each count that is not zero. When the time ran out,
 * a line says how many events may still be in the calendar, or that none could be checked. TalkBack reads the report as
 * one item and announces it when it appears.
 */
@Composable
private fun CalendarReportLines(report: CleanupReport) {
    val lines = listOf(
        ReportLine(R.plurals.home_calendar_failed, report.failed),
        ReportLine(R.plurals.home_calendar_not_reached, report.notReached, HomeTags.CALENDAR_NOT_REACHED),
        ReportLine(R.plurals.home_calendar_extra, report.extraCopies),
        ReportLine(R.plurals.home_calendar_skipped, report.skipped),
        ReportLine(R.plurals.home_calendar_handed_off, report.handedOff),
        // The person's records are wiped next, so MedSilo cannot follow these up; the lines say so.
        ReportLine(R.plurals.home_calendar_waiting, report.waiting, HomeTags.CALENDAR_WAITING),
        ReportLine(R.plurals.home_calendar_still_there, report.stillThere, HomeTags.CALENDAR_STILL_THERE),
    )
    Column(
        Modifier.testTag(HomeTags.CALENDAR_REPORT).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        lines.filter { it.count > 0 }.forEach { line ->
            Text(
                pluralStringResource(line.plural, line.count, line.count),
                Modifier.testTag(line.tag),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        if (report.unchecked) {
            Text(
                stringResource(R.string.home_calendar_unchecked),
                Modifier.testTag(HomeTags.CALENDAR_UNCHECKED),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

/** One counted line of the calendar report: [plural] shown with [count], tagged [tag]. */
private data class ReportLine(val plural: Int, val count: Int, val tag: String = HomeTags.CALENDAR_REPORT_LINE)

/** The name shown for the person whose records are open. */
@Composable
internal fun activePersonName(state: HomeUiState): String {
    val active = state.people.firstOrNull { it.id == (state.openId ?: state.activeId) }
    return if (active == null) stringResource(R.string.person_me) else personName(active)
}

@Composable
private fun personName(person: PersonRecord): String = if (person.id ==
    PersonRegistry.DEFAULT_ID
) {
    stringResource(R.string.person_me)
} else {
    person.label
}

/** A neutral message above the people. TalkBack reads it as one item and announces it when it appears. */
@Composable
private fun HomeNotice(lines: List<String>, tag: String) {
    Card(
        Modifier.fillMaxWidth().testTag(tag).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Outlined.Info, contentDescription = null)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                lines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
            }
        }
    }
}

@Composable
private fun AddPersonDialog(rejected: Boolean, onAdd: (String) -> Unit, onDismiss: () -> Unit) {
    // Not saved state: a typed name must not reach the saved instance state of the app.
    var name by remember { mutableStateOf("") }
    Dialog(onDismissRequest = onDismiss) {
        SecureFlagPolicy.SecureOn()
        Card {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.home_add_person), style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.home_person_name)) },
                    singleLine = true,
                    isError = rejected,
                )
                if (rejected) {
                    Text(stringResource(R.string.home_name_rejected), color = MaterialTheme.colorScheme.error)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
                    TextButton(onClick = { onAdd(name) }, enabled = name.isNotBlank()) { Text(stringResource(R.string.action_add)) }
                }
            }
        }
    }
}

@Composable
private fun PersonRow(person: PersonRecord, available: Boolean, canDelete: Boolean, onSelect: () -> Unit, onDelete: () -> Unit) {
    val owner = person.id == PersonRegistry.DEFAULT_ID
    // The id is the person's registry id, never their name.
    Card(Modifier.fillMaxWidth().clickable(enabled = available, onClick = onSelect).testTag("person_row_${person.id}")) {
        Row(
            Modifier.padding(16.dp).fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The name takes the room left by the button, so the button label never breaks at a large font size.
            Column(Modifier.weight(1f)) {
                Text(personName(person), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (!available) {
                    Text(stringResource(R.string.home_unavailable), color = MaterialTheme.colorScheme.error)
                }
            }
            if (!owner && canDelete) {
                TextButton(onClick = onDelete) {
                    Text(stringResource(if (available) R.string.home_delete else R.string.home_finish_delete))
                }
            }
        }
    }
}

@Composable
private fun ConfirmDeleteDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        SecureFlagPolicy.SecureOn()
        Card {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.home_delete_title), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.home_delete_body))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
                    TextButton(onClick = onConfirm) { Text(stringResource(R.string.home_delete)) }
                }
            }
        }
    }
}
