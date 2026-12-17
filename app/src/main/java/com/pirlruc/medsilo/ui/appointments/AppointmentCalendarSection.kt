package com.pirlruc.medsilo.ui.appointments

import androidx.annotation.StringRes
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
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.domain.appointment.CalendarSection
import com.pirlruc.medsilo.domain.appointment.CalendarSection.Kind
import com.pirlruc.medsilo.domain.appointment.Notices
import com.pirlruc.medsilo.ui.records.TouchTarget
import com.pirlruc.medsilo.ui.records.currentLocale
import java.time.Instant
import java.time.ZoneId

/** The detail's calendar section: where the event stands, what changed, and the actions this state allows. */
@Composable
internal fun AppointmentCalendarSection(
    view: AppointmentView,
    panel: CalendarPanel,
    onEvent: (AppointmentDetailEvent) -> Unit,
    onSettings: () -> Unit,
) {
    val section = panel.section ?: CalendarSection(Kind.NOT_ADDED)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stateText(section),
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (section.kind == Kind.STILL_IN_CALENDAR) FontWeight.SemiBold else null,
            modifier = Modifier.testTag(AppointmentTags.CAL_STATE),
        )
        if (section.kind == Kind.STILL_IN_CALENDAR) StillInCalendar(section)
        Notices(section)
        if (section.updateWaiting) {
            Text(
                stringResource(R.string.cal_not_updated),
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.testTag(AppointmentTags.CAL_NOT_UPDATED),
            )
        }
        panel.note?.let { Note(it, onEvent) }
        if (panel.working != null) {
            Working()
        } else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                CalendarAppointmentActions.of(section, panel.directMode, view.cancelled).forEach { action ->
                    ActionButton(action) { onEvent(CalendarPanelEvent.Ask(action.work)) }
                }
            }
        }
        TextButton(onClick = onSettings, modifier = Modifier.heightIn(min = TouchTarget).testTag(AppointmentTags.CAL_SETTINGS)) {
            Text(stringResource(R.string.cal_settings))
        }
    }
}

/** One button of the section: [label], its [work], whether it is the main one, and its test tag. */
internal data class CalendarAction(@param:StringRes val label: Int, val work: CalendarWork, val primary: Boolean, val tag: String)

/**
 * What the detail adds under "Still in your calendar": why, and, when MedSilo never read the event's id (so "Open in
 * calendar" cannot be offered), where to delete it instead.
 */
@Composable
private fun StillInCalendar(section: CalendarSection) {
    Text(stringResource(R.string.cal_still_there_body), style = MaterialTheme.typography.bodyMedium)
    if (section.eventId == null) {
        Text(
            stringResource(R.string.cal_delete_in_app),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.testTag(AppointmentTags.CAL_DELETE_IN_APP),
        )
    }
}

/** Which actions each state offers. Pure, so every branch is unit-tested. */
internal object CalendarAppointmentActions {
    private val add = CalendarAction(R.string.cal_add, CalendarWork.ADD, true, AppointmentTags.CAL_ADD)
    private val addAgain = add.copy(label = R.string.cal_add_again)
    private val openApp = CalendarAction(R.string.cal_open_app, CalendarWork.HAND_OFF, true, AppointmentTags.CAL_OPEN_APP)
    private val openAgain = openApp.copy(label = R.string.cal_open_app_again)
    private val update = CalendarAction(R.string.cal_update, CalendarWork.UPDATE, true, AppointmentTags.CAL_UPDATE)
    private val check = CalendarAction(R.string.cal_check_text, CalendarWork.CONFIRM_PENDING, true, AppointmentTags.CAL_CHECK_TEXT)
    private val remove = CalendarAction(R.string.cal_remove, CalendarWork.REMOVE, false, AppointmentTags.CAL_REMOVE)
    private val share = CalendarAction(R.string.cal_share_file, CalendarWork.SHARE, false, AppointmentTags.CAL_SHARE)
    private val openEvent = CalendarAction(R.string.cal_open_event, CalendarWork.OPEN_EVENT, true, AppointmentTags.CAL_OPEN_EVENT)
    private val tryAgain = CalendarAction(R.string.cal_try_again, CalendarWork.TRY_AGAIN, false, AppointmentTags.CAL_TRY_AGAIN)

    /** What a cancelled appointment still offers: only ways to get its event out of the calendar. */
    private val removals = setOf(CalendarWork.REMOVE, CalendarWork.TRY_AGAIN, CalendarWork.OPEN_EVENT)

    /**
     * The actions for [section]. [direct] is this person's direct mode (setting and permission). A cancelled appointment
     * can only lose its event. A closed gate that still holds an event offers nothing that would make a second one. An
     * event that came back in the calendar offers "Open in calendar" when its id is known and "Try again" when the gate is
     * open; nothing that would write it again.
     */
    fun of(section: CalendarSection, direct: Boolean, cancelled: Boolean): List<CalendarAction> {
        val main = when (section.kind) {
            Kind.LINKED -> listOfNotNull(update.takeIf { section.updateWaiting }, remove)
            Kind.CONFIRM_TEXT -> listOf(check, remove)
            Kind.PENDING -> emptyList()
            Kind.STILL_IN_CALENDAR -> listOfNotNull(openEvent.takeIf { section.eventId != null }, tryAgain.takeIf { section.canRetry })
            else -> toAdd(section, direct)
        }
        return if (cancelled) main.filter { it.work in removals } else main + share
    }

    /** No managed event yet, or one gone: add it directly in direct mode, otherwise hand it to the calendar app. */
    private fun toAdd(section: CalendarSection, direct: Boolean): List<CalendarAction> = when (section.kind) {
        Kind.NOT_ADDED -> listOf(add)
        Kind.GONE -> listOf(if (direct) addAgain else openApp)
        Kind.OPENED_IN_CALENDAR_APP -> listOf(if (direct) add else openAgain)
        else -> if (section.holdsEvent) emptyList() else listOf(openApp)
    }
}

@Composable
private fun ActionButton(action: CalendarAction, onClick: () -> Unit) {
    val modifier = Modifier.heightIn(min = TouchTarget).testTag(action.tag)
    if (action.primary) {
        Button(onClick = onClick, modifier = modifier) { Text(stringResource(action.label)) }
    } else {
        OutlinedButton(onClick = onClick, modifier = modifier) { Text(stringResource(action.label)) }
    }
}

@Composable
private fun stateText(section: CalendarSection): String = when (section.kind) {
    Kind.OPENED_IN_CALENDAR_APP -> stringResource(R.string.cal_opened, openedOn(section.openedAtMs))
    Kind.DIRECT_OFF -> stringResource(if (section.holdsEvent) R.string.cal_direct_off_event else R.string.appt_calendar_none)
    else -> stringResource(CalendarStateText.of(section))
}

/** The sentence of each state that takes no argument. Pure. */
internal object CalendarStateText {
    private val texts = mapOf(
        Kind.NOT_ADDED to R.string.appt_calendar_none,
        Kind.PENDING to R.string.cal_pending,
        Kind.CONFIRM_TEXT to R.string.cal_confirm_text,
        Kind.LINKED to R.string.cal_linked,
        Kind.STILL_IN_CALENDAR to R.string.cal_still_there,
        Kind.GONE to R.string.cal_gone,
        Kind.ACCESS_OFF to R.string.cal_access_off,
        Kind.DIRECT_OFF to R.string.appt_calendar_none,
        Kind.NO_PROVIDER to R.string.cal_no_storage,
        Kind.CHOOSE_CALENDAR to R.string.cal_choose_again,
        Kind.OPENED_IN_CALENDAR_APP to R.string.cal_opened,
    )

    @StringRes
    fun of(kind: Kind): Int = texts.getValue(kind)

    /** As [of] for the kind, except that a pending removal says it waits for the calendar's sync. */
    @StringRes
    fun of(section: CalendarSection): Int {
        val removing = section.kind == Kind.PENDING && section.removing
        return if (removing) R.string.cal_removing else of(section.kind)
    }
}

/** The day the calendar app was opened, in the device zone. */
@Composable
private fun openedOn(atMs: Long?): String {
    val day = Instant.ofEpochMilli(atMs ?: 0L).atZone(ZoneId.systemDefault()).toLocalDate()
    return AppointmentText.weekdayDate(day, currentLocale())
}

@Composable
private fun Notices(section: CalendarSection) {
    listOf(
        Triple(Notices.CHANGED_IN_CALENDAR, R.string.cal_notice_changed, AppointmentTags.CAL_NOTICE_CHANGED),
        Triple(Notices.ZONE_RULES_CHANGED, R.string.cal_notice_zone, AppointmentTags.CAL_NOTICE_ZONE),
        Triple(Notices.EXTRA_COPY, R.string.cal_notice_copy, AppointmentTags.CAL_NOTICE_COPY),
    ).filter { Notices.has(section.notices, it.first) }.forEach { (_, text, tag) ->
        Text(
            stringResource(text),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.tertiary,
            modifier = Modifier.testTag(tag),
        )
    }
}

@Composable
private fun Note(note: CalendarNote, onEvent: (AppointmentDetailEvent) -> Unit) {
    Card(Modifier.fillMaxWidth().testTag(AppointmentTags.CAL_NOTE).semantics { liveRegion = LiveRegionMode.Polite }) {
        Text(
            noteText(note),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp),
        )
        Row(Modifier.fillMaxWidth().padding(end = 8.dp), horizontalArrangement = Arrangement.End) {
            TextButton(
                onClick = { onEvent(CalendarPanelEvent.DismissNote) },
                modifier = Modifier.heightIn(min = TouchTarget).testTag(AppointmentTags.CAL_NOTE_DISMISS),
            ) { Text(stringResource(R.string.action_dismiss)) }
        }
    }
}

@Composable
private fun noteText(note: CalendarNote): String = when (note.kind) {
    CalendarNote.Kind.COPIES_LEFT -> pluralStringResource(R.plurals.cal_note_copies_left, note.count, note.count)
    else -> stringResource(CalendarNoteText.of(note.kind))
}

/** The string of each note kind but the counted one. Pure. */
internal object CalendarNoteText {
    private val texts = mapOf(
        CalendarNote.Kind.NO_CALENDAR_APP to R.string.cal_note_no_app,
        CalendarNote.Kind.NO_APP_FOR_FILE to R.string.export_share_no_app,
        CalendarNote.Kind.EXPORT_FAILED to R.string.cal_note_export_failed,
        CalendarNote.Kind.UPDATES_OFF to R.string.cal_note_updates_off,
        CalendarNote.Kind.ACCESS_OFF to R.string.cal_access_off,
        CalendarNote.Kind.NO_STORAGE to R.string.cal_no_storage,
        CalendarNote.Kind.CHOOSE_CALENDAR to R.string.cal_choose_again,
        CalendarNote.Kind.TEXT_CHANGED to R.string.cal_note_text_changed,
        CalendarNote.Kind.BUSY to R.string.cal_note_busy,
        CalendarNote.Kind.FAILED to R.string.cal_note_failed,
        CalendarNote.Kind.REMOVAL_PENDING to R.string.cal_note_removal_pending,
        CalendarNote.Kind.NOT_UPDATED to R.string.cal_not_updated,
        CalendarNote.Kind.COPIES_LEFT to R.string.cal_notice_copy,
        CalendarNote.Kind.WAITING_FOR_SYNC to R.string.cal_note_waiting,
        CalendarNote.Kind.CAME_BACK to R.string.cal_note_came_back,
        CalendarNote.Kind.DELETE_IN_CALENDAR_APP to R.string.cal_delete_in_app,
        CalendarNote.Kind.REMOVE_FIRST to R.string.cal_note_remove_first,
    )

    @StringRes
    fun of(kind: CalendarNote.Kind): Int = texts.getValue(kind)
}

@Composable
private fun Working() {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag(AppointmentTags.CAL_WORKING)) {
        CircularProgressIndicator(Modifier.size(24.dp))
        Text(stringResource(R.string.cal_working), modifier = Modifier.padding(start = 12.dp))
    }
}
