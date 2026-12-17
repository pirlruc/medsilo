package com.pirlruc.medsilo.ui.appointments

import androidx.annotation.StringRes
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
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.ExtendedFloatingActionButton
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.domain.appointment.Appointment
import com.pirlruc.medsilo.domain.appointment.AppointmentStatus
import com.pirlruc.medsilo.domain.appointment.CalendarBadge
import com.pirlruc.medsilo.ui.records.ErrorState
import com.pirlruc.medsilo.ui.records.Load
import com.pirlruc.medsilo.ui.records.LoadingState
import com.pirlruc.medsilo.ui.records.MessageState
import com.pirlruc.medsilo.ui.records.RecordsTopBar
import com.pirlruc.medsilo.ui.records.TouchTarget

/** Upcoming and past appointments with search, and Add. */
@Composable
fun AppointmentListScreen(state: AppointmentListUiState, onEvent: (AppointmentListEvent) -> Unit, navigation: AppointmentListNavigation) {
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize().testTag(AppointmentTags.LIST),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                RecordsTopBar(stringResource(R.string.appt_title), navigation.back) {
                    IconButton(onClick = navigation.settings, modifier = Modifier.testTag(AppointmentTags.CALENDAR_SETTINGS_OPEN)) {
                        Icon(Icons.Filled.CalendarMonth, contentDescription = stringResource(R.string.cal_settings))
                    }
                }
            }
            when (state) {
                AppointmentListUiState.Closed -> item { MessageState(stringResource(R.string.appt_closed), AppointmentTags.CLOSED) }
                is AppointmentListUiState.Open -> open(state, onEvent, navigation.open)
            }
        }
        if (state is AppointmentListUiState.Open) {
            ExtendedFloatingActionButton(
                onClick = navigation.add,
                icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                text = { Text(stringResource(R.string.appt_add)) },
                modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp).testTag(AppointmentTags.ADD),
            )
        }
    }
}

private fun LazyListScope.open(state: AppointmentListUiState.Open, onEvent: (AppointmentListEvent) -> Unit, onOpen: (String) -> Unit) {
    // Events of deleted appointments come first: they have no row of their own below.
    if (state.leftovers.leftovers.isNotEmpty()) item { LeftoverBannerCard(state.leftovers, onEvent) }
    item { SearchField(state.query, onEvent) }
    when (val content = state.content) {
        Load.Loading -> item { LoadingState() }
        Load.Failed -> item { ErrorState(stringResource(R.string.appt_load_failed)) { onEvent(AppointmentListEvent.Retry) } }
        is Load.Ready -> ready(content.value, state.searching, onEvent, onOpen)
    }
}

private fun LazyListScope.ready(
    content: AppointmentListContent,
    searching: Boolean,
    onEvent: (AppointmentListEvent) -> Unit,
    onOpen: (String) -> Unit,
) {
    if (content.isEmpty) {
        item { if (searching) NoMatches(onEvent) else MessageState(stringResource(R.string.appt_empty), AppointmentTags.EMPTY) }
        return
    }
    section(UPCOMING, content.buckets.upcoming, content, onOpen)
    section(PAST, content.buckets.past, content, onOpen)
}

/** One bucket's heading and empty line, with their tags. */
private class Bucket(val title: Int, val tag: String, val empty: Int, val emptyTag: String)

private val UPCOMING =
    Bucket(R.string.appt_upcoming, AppointmentTags.UPCOMING, R.string.appt_empty_upcoming, AppointmentTags.EMPTY_UPCOMING)
private val PAST = Bucket(R.string.appt_past, AppointmentTags.PAST, R.string.appt_empty_past, AppointmentTags.EMPTY_PAST)

private fun LazyListScope.section(bucket: Bucket, rows: List<Appointment>, content: AppointmentListContent, onOpen: (String) -> Unit) {
    item { SectionHeading(stringResource(bucket.title), bucket.tag) }
    if (rows.isEmpty()) {
        item {
            Text(stringResource(bucket.empty), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag(bucket.emptyTag))
        }
    } else {
        items(rows, key = { it.id }) { AppointmentRow(it, ListBadges.of(it, content), onOpen) }
    }
}

@Composable
private fun SectionHeading(text: String, tag: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp).semantics { heading() }.testTag(tag))
}

@Composable
private fun SearchField(query: String, onEvent: (AppointmentListEvent) -> Unit) {
    OutlinedTextField(
        value = query,
        onValueChange = { onEvent(AppointmentListEvent.Search(it)) },
        label = { Text(stringResource(R.string.appt_search)) },
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag(AppointmentTags.SEARCH),
    )
}

@Composable
private fun NoMatches(onEvent: (AppointmentListEvent) -> Unit) {
    MessageState(stringResource(R.string.appt_no_matches), AppointmentTags.NO_MATCHES) {
        TextButton(
            onClick = { onEvent(AppointmentListEvent.ClearSearch) },
            modifier = Modifier.heightIn(min = TouchTarget).testTag(AppointmentTags.CLEAR_SEARCH),
        ) { Text(stringResource(R.string.appt_clear_search)) }
    }
}

/** One appointment: when, what, with whom and where, and its badges. */
@Composable
private fun AppointmentRow(appointment: Appointment, badges: List<ListBadge>, onOpen: (String) -> Unit) {
    Card(
        Modifier.fillMaxWidth().heightIn(min = TouchTarget).clickable {
            onOpen(appointment.id)
        }.testTag(AppointmentTags.row(appointment.id)),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                whenText(appointment.time),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                appointment.reason ?: stringResource(R.string.appt_untitled),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            listOfNotNull(appointment.provider, appointment.place).takeIf { it.isNotEmpty() }?.let {
                Text(it.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Badges(appointment, badges)
        }
    }
}

@Composable
private fun Badges(appointment: Appointment, badges: List<ListBadge>) {
    if (badges.isEmpty()) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        badges.forEach { badge ->
            val text = when (badge) {
                ListBadge.OTHER_ZONE -> stringResource(R.string.appt_zone_label, AppointmentText.zoneName(appointment.time.zone.id))
                else -> stringResource(ListBadges.text(badge))
            }
            AppointmentBadge(text, AppointmentTags.badge(appointment.id, badge), error = badge.error)
        }
    }
}

/** A badge of a list row. [error] badges use the error colour. */
internal enum class ListBadge(val error: Boolean = false) {
    CANCELLED(error = true),
    VISIT,
    IN_CALENDAR,
    OPENED_IN_CALENDAR_APP,
    GONE_FROM_CALENDAR,
    CHANGED_IN_CALENDAR,
    STILL_IN_CALENDAR,
    OTHER_ZONE,
}

/** Which badges a row shows, in order. A planned appointment in this phone's zone with no link shows none. Pure. */
internal object ListBadges {
    private val calendar = mapOf(
        CalendarBadge.IN_CALENDAR to ListBadge.IN_CALENDAR,
        CalendarBadge.OPENED_IN_CALENDAR_APP to ListBadge.OPENED_IN_CALENDAR_APP,
        CalendarBadge.GONE to ListBadge.GONE_FROM_CALENDAR,
        CalendarBadge.CHANGED_IN_CALENDAR to ListBadge.CHANGED_IN_CALENDAR,
        CalendarBadge.STILL_IN_CALENDAR to ListBadge.STILL_IN_CALENDAR,
    )
    private val texts = mapOf(
        ListBadge.CANCELLED to R.string.appt_badge_cancelled,
        ListBadge.VISIT to R.string.appt_badge_visit,
        ListBadge.IN_CALENDAR to R.string.cal_badge_in_calendar,
        ListBadge.OPENED_IN_CALENDAR_APP to R.string.cal_badge_opened,
        ListBadge.GONE_FROM_CALENDAR to R.string.cal_badge_gone,
        ListBadge.CHANGED_IN_CALENDAR to R.string.cal_badge_changed,
        ListBadge.STILL_IN_CALENDAR to R.string.cal_badge_still,
        ListBadge.OTHER_ZONE to R.string.appt_zone_label,
    )

    fun of(appointment: Appointment, content: AppointmentListContent): List<ListBadge> = listOfNotNull(
        ListBadge.CANCELLED.takeIf { appointment.status == AppointmentStatus.CANCELLED },
        ListBadge.VISIT.takeIf { appointment.id in content.linked },
        content.calendar[appointment.id]?.let(calendar::getValue),
        ListBadge.OTHER_ZONE.takeIf { appointment.time.zone != content.deviceZone },
    )

    @StringRes
    fun text(badge: ListBadge): Int = texts.getValue(badge)
}
