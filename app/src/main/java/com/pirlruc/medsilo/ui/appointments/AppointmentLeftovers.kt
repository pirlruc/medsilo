package com.pirlruc.medsilo.ui.appointments

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.ui.records.TouchTarget
import com.pirlruc.medsilo.ui.records.currentLocale
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * The list's banner for events of deleted appointments that MedSilo still tracks. [launch] is an event id the route has
 * not opened yet; [working] is the key whose "Try again" runs; [note] is the line its outcome left.
 */
data class LeftoverBanner(
    val leftovers: List<LeftoverView> = emptyList(),
    val note: CalendarNote? = null,
    val launch: Long? = null,
    val working: String? = null,
) {
    /** Nothing in flight, so a tap may start something. */
    val idle: Boolean get() = launch == null && working == null
}

/** What the person did in the leftover banner. */
sealed interface LeftoverEvent : AppointmentListEvent {
    /** "Open in calendar" for provider event [eventId]. */
    data class Open(val eventId: Long) : LeftoverEvent

    /** "Try again" for the leftover [key]. */
    data class TryAgain(val key: String) : LeftoverEvent

    /** The route made [LeftoverBanner.launch]; [ok] is false when no app could take it. */
    data class Launched(val ok: Boolean) : LeftoverEvent

    data object DismissNote : LeftoverEvent
}

/** The one reducer of the banner. Pure. */
object LeftoverReducer {
    fun loaded(banner: LeftoverBanner, leftovers: List<LeftoverView>): LeftoverBanner = banner.copy(leftovers = leftovers)

    fun event(banner: LeftoverBanner, event: LeftoverEvent): LeftoverBanner = when (event) {
        is LeftoverEvent.Open -> if (banner.idle) banner.copy(launch = event.eventId, note = null) else banner
        is LeftoverEvent.TryAgain -> if (banner.idle) banner.copy(working = event.key, note = null) else banner
        is LeftoverEvent.Launched -> banner.copy(
            launch = null,
            note = if (event.ok) banner.note else CalendarNote(CalendarNote.Kind.DELETE_IN_CALENDAR_APP),
        )
        LeftoverEvent.DismissNote -> banner.copy(note = null)
    }

    /** "Try again" came back with [outcome] (null: it threw). */
    fun triedAgain(banner: LeftoverBanner, outcome: CalendarOutcome?): LeftoverBanner =
        banner.copy(working = null, note = CalendarPanelReducer.noteOf(outcome, stillInCalendar = true))
}

/** When a leftover event starts: its day, and its minute of the day (null for an all-day event). */
data class LeftoverWhen(val date: LocalDate, val minuteOfDay: Int?)

/** Pure date logic of a leftover, so every branch is unit-tested. */
object LeftoverTimes {
    private const val MINUTES_PER_HOUR = 60

    /**
     * When [leftover] starts, as MedSilo wrote it: an all-day event on its UTC day (the calendar's rule), a timed one in
     * its own zone, or in [fallback] when that zone is unknown. Null when MedSilo never recorded the start.
     */
    fun of(leftover: LeftoverView, fallback: ZoneId): LeftoverWhen? {
        val start = leftover.startMs?.let(Instant::ofEpochMilli) ?: return null
        if (leftover.allDay) return LeftoverWhen(start.atOffset(ZoneOffset.UTC).toLocalDate(), null)
        val zone = leftover.timezone?.takeIf { it in ZoneId.getAvailableZoneIds() }?.let(ZoneId::of) ?: fallback
        val local = start.atZone(zone).toLocalDateTime()
        return LeftoverWhen(local.toLocalDate(), local.hour * MINUTES_PER_HOUR + local.minute)
    }
}

/**
 * "N deleted appointments are still in your calendar", then one row per event: when it is, whether it waits for the
 * calendar's sync or came back, "Open in calendar" and "Try again". It shows no appointment text and no name: the
 * appointment is deleted. The title is a heading; the note is announced when it appears.
 */
@Composable
internal fun LeftoverBannerCard(banner: LeftoverBanner, onEvent: (LeftoverEvent) -> Unit) {
    val count = banner.leftovers.size
    Card(
        Modifier.fillMaxWidth().testTag(AppointmentTags.LEFTOVERS),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                pluralStringResource(R.plurals.cal_leftover_title, count, count),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.semantics { heading() },
            )
            banner.leftovers.forEachIndexed { index, leftover ->
                if (index > 0) HorizontalDivider()
                LeftoverRow(index, leftover, banner, onEvent)
            }
            banner.note?.let { LeftoverNote(it, onEvent) }
        }
    }
}

@Composable
private fun LeftoverRow(index: Int, leftover: LeftoverView, banner: LeftoverBanner, onEvent: (LeftoverEvent) -> Unit) {
    Column(Modifier.testTag(AppointmentTags.leftover(index)), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(leftoverWhen(leftover), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
        Text(
            stringResource(if (leftover.stillThere) R.string.cal_leftover_still else R.string.cal_leftover_waiting),
            style = MaterialTheme.typography.bodyMedium,
        )
        if (banner.working == leftover.key) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(24.dp))
                Text(stringResource(R.string.cal_working), modifier = Modifier.padding(start = 12.dp))
            }
        } else {
            LeftoverActions(index, leftover, banner.idle, onEvent)
        }
    }
}

@Composable
private fun LeftoverActions(index: Int, leftover: LeftoverView, idle: Boolean, onEvent: (LeftoverEvent) -> Unit) {
    val eventId = leftover.eventId
    if (eventId == null && !leftover.stillThere) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (eventId != null) {
            Button(
                onClick = { onEvent(LeftoverEvent.Open(eventId)) },
                enabled = idle,
                modifier = Modifier.heightIn(min = TouchTarget).testTag(AppointmentTags.leftoverOpen(index)),
            ) { Text(stringResource(R.string.cal_open_event)) }
        }
        if (leftover.stillThere) {
            OutlinedButton(
                onClick = { onEvent(LeftoverEvent.TryAgain(leftover.key)) },
                enabled = idle,
                modifier = Modifier.heightIn(min = TouchTarget).testTag(AppointmentTags.leftoverTryAgain(index)),
            ) { Text(stringResource(R.string.cal_try_again)) }
        }
    }
}

@Composable
private fun LeftoverNote(note: CalendarNote, onEvent: (LeftoverEvent) -> Unit) {
    Column(Modifier.fillMaxWidth().testTag(AppointmentTags.LEFTOVER_NOTE).semantics { liveRegion = LiveRegionMode.Polite }) {
        Text(stringResource(CalendarNoteText.of(note.kind)), style = MaterialTheme.typography.bodyMedium)
        TextButton(
            onClick = { onEvent(LeftoverEvent.DismissNote) },
            modifier = Modifier.align(Alignment.End).heightIn(min = TouchTarget).testTag(AppointmentTags.LEFTOVER_NOTE_DISMISS),
        ) { Text(stringResource(R.string.action_dismiss)) }
    }
}

/** "Wed, 16 Dec 2026 · 10:30", "… · All day", or "Date not known". */
@Composable
private fun leftoverWhen(leftover: LeftoverView): String {
    val start = LeftoverTimes.of(leftover, ZoneId.systemDefault()) ?: return stringResource(R.string.cal_leftover_no_date)
    val locale = currentLocale()
    val hours = start.minuteOfDay?.let { AppointmentText.clock(it, locale) } ?: stringResource(R.string.appt_all_day)
    return stringResource(R.string.appt_date_time, AppointmentText.weekdayDate(start.date, locale), hours)
}
