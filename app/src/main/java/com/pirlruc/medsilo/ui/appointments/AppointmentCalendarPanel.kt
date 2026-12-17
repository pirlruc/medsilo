package com.pirlruc.medsilo.ui.appointments

import com.pirlruc.medsilo.domain.appointment.Appointment
import com.pirlruc.medsilo.domain.appointment.CalendarSection
import com.pirlruc.medsilo.domain.appointment.DirectGate
import com.pirlruc.medsilo.domain.appointment.EventLabels
import com.pirlruc.medsilo.domain.appointment.EventText
import com.pirlruc.medsilo.domain.export.ExportDestination
import com.pirlruc.medsilo.domain.export.PlainExportWarning
import com.pirlruc.medsilo.export.ExportFiles

/**
 * One calendar action of the detail. Every one but [REMOVE], [TRY_AGAIN] and [OPEN_EVENT] shows the "leaves MedSilo's
 * encryption" warning first: those three send no text.
 */
enum class CalendarWork {
    /** Direct mode: MedSilo writes the event into the chosen calendar. */
    ADD,

    /** Opens the calendar app with the event (`ACTION_INSERT`). */
    HAND_OFF,

    /** Direct mode: pushes text that changed since the person last accepted it. */
    UPDATE,

    /** Direct mode: a pending add whose text changed before it reached the calendar. */
    CONFIRM_PENDING,

    /** Shares the appointment as an `.ics` file. */
    SHARE,

    /** Removes MedSilo's event from the calendar. */
    REMOVE,

    /** `STILL_IN_CALENDAR`: one more delete, chosen by the person. */
    TRY_AGAIN,

    /** `STILL_IN_CALENDAR`: opens the event in the calendar app (`ACTION_VIEW` on its id), so the person can delete it there. */
    OPEN_EVENT,
}

/**
 * The warning on screen and the exact [text] it shows. [secondEvent] adds the line that the calendar app may already
 * hold an event from an earlier hand-off, so a second event would follow. [copyMayExist] adds the line that an event
 * MedSilo can no longer find may still be in the calendar. The text's hash is what the writer is told the person accepted.
 */
data class CalendarWarning(
    val work: CalendarWork,
    val warning: PlainExportWarning,
    val text: EventText,
    val secondEvent: Boolean = false,
    val copyMayExist: Boolean = false,
) {
    val hash: String get() = text.hash()
}

/** Something the route must launch once: the calendar app, or the share sheet. The route answers with `Launched`. */
sealed interface CalendarLaunch {
    /** The calendar app's insert screen with [text] at [appointment]'s time. */
    data class HandOff(val appointment: Appointment, val text: EventText) : CalendarLaunch

    /** The share sheet for [export]. */
    data class Share(val export: ExportFiles.Export) : CalendarLaunch

    /** The calendar app's view of the provider event [eventId]. It carries the id only. */
    data class ViewEvent(val eventId: Long) : CalendarLaunch
}

/** A one-off line under the calendar section after an action. [count] is for [Kind.COPIES_LEFT]. */
data class CalendarNote(val kind: Kind, val count: Int = 0) {
    enum class Kind {
        NO_CALENDAR_APP,
        NO_APP_FOR_FILE,
        EXPORT_FAILED,
        UPDATES_OFF,
        ACCESS_OFF,
        NO_STORAGE,
        CHOOSE_CALENDAR,
        TEXT_CHANGED,
        BUSY,
        FAILED,
        REMOVAL_PENDING,
        COPIES_LEFT,
        NOT_UPDATED,

        /** The delete went through here; the calendar finishes it when it syncs. */
        WAITING_FOR_SYNC,

        /** The event is live in the calendar after MedSilo deleted it. */
        CAME_BACK,

        /** No app could show the event: the person deletes it in their calendar app. */
        DELETE_IN_CALENDAR_APP,

        /** A write was refused because the event came back in the calendar: it is removed there first. */
        REMOVE_FIRST,
    }
}

/**
 * The calendar part of the detail. [section] is null until the first read. [setting] names the target calendar in the
 * direct-mode warning. [working] is the action in flight; [launch] is a launch the route has not made yet.
 */
data class CalendarPanel(
    val section: CalendarSection? = null,
    val directMode: Boolean = false,
    val setting: CalendarSettingView = CalendarSettingView(),
    val warning: CalendarWarning? = null,
    val working: CalendarWork? = null,
    val note: CalendarNote? = null,
    val launch: CalendarLaunch? = null,
) {
    /** True while MedSilo may keep an event of its own for this appointment and can reach the calendar. */
    val managed: Boolean get() = section?.kind in MANAGED

    /** True when the calendar app was opened with the event before. */
    val handedOff: Boolean get() = section?.kind == CalendarSection.Kind.OPENED_IN_CALENDAR_APP

    private companion object {
        val MANAGED = setOf(CalendarSection.Kind.LINKED, CalendarSection.Kind.PENDING, CalendarSection.Kind.CONFIRM_TEXT)
    }
}

/** Builds the warnings of the detail. Pure: the text is the appointment's own [EventText], never built here. */
object CalendarWarnings {
    /**
     * The warning for [work] on [appointment]. Direct mode names [setting]'s calendar and adds the reminder line.
     * [secondEvent] (the event was handed off before) adds the second-event line to a hand-off or a direct add.
     * [eventGone] (MedSilo can no longer find its event) adds the line that a copy may already be in the calendar.
     */
    fun of(
        work: CalendarWork,
        appointment: Appointment,
        labels: EventLabels,
        setting: CalendarSettingView,
        secondEvent: Boolean,
        eventGone: Boolean = false,
    ): CalendarWarning {
        val text = EventText.of(appointment, labels)
        val destination = when (work) {
            CalendarWork.HAND_OFF -> ExportDestination.CALENDAR_HANDOFF
            CalendarWork.SHARE -> ExportDestination.SHARE
            else -> ExportDestination.CALENDAR_DIRECT
        }
        val direct = destination == ExportDestination.CALENDAR_DIRECT
        val warning = PlainExportWarning(
            destination = destination,
            preview = text.lines(),
            calendarName = if (direct) target(setting) else null,
            reminderSet = direct && text.reminderSet,
        )
        val makesAnEvent = work in MAKES_AN_EVENT
        return CalendarWarning(work, warning, text, secondEvent && makesAnEvent, eventGone && makesAnEvent)
    }

    /** The work that puts a new event in the calendar: after a hand-off, either one may make a second event. */
    private val MAKES_AN_EVENT = setOf(CalendarWork.HAND_OFF, CalendarWork.ADD)

    /** "<calendar> (<account>)", or null when no calendar is chosen. It is shown only, never stored or logged. */
    fun target(setting: CalendarSettingView): String? {
        val name = setting.displayName?.takeIf { setting.calendarId != null && it.isNotBlank() } ?: return null
        val account = setting.accountName?.takeIf { it.isNotBlank() } ?: return name
        return "$name ($account)"
    }
}

/** Anything the calendar panel reducer handles. */
sealed interface CalendarPanelAction : AppointmentDetailAction

/** What the person did in the calendar section. */
sealed interface CalendarPanelEvent :
    CalendarPanelAction,
    AppointmentDetailEvent {
    /** Asks for [work]: the view model builds its warning, or starts [CalendarWork.REMOVE] at once. */
    data class Ask(val work: CalendarWork) : CalendarPanelEvent

    data object Continue : CalendarPanelEvent

    data object CancelWarning : CalendarPanelEvent

    /** The route made the [CalendarPanel.launch]; [ok] is false when no app could take it. */
    data class Launched(val ok: Boolean) : CalendarPanelEvent

    data object DismissNote : CalendarPanelEvent
}

/** What came back from the calendar side. */
sealed interface CalendarPanelResult :
    CalendarPanelAction,
    AppointmentDetailResult {
    data class Loaded(val section: CalendarSection?, val directMode: Boolean, val setting: CalendarSettingView) : CalendarPanelResult

    data class ShowWarning(val warning: CalendarWarning) : CalendarPanelResult

    /** [work] started without a warning (Remove). */
    data class Started(val work: CalendarWork) : CalendarPanelResult

    data class Launch(val launch: CalendarLaunch) : CalendarPanelResult

    /** [outcome] null: the call threw. */
    data class Done(val work: CalendarWork, val outcome: CalendarOutcome?) : CalendarPanelResult
}

/** The one reducer of the calendar section. Pure. */
object CalendarPanelReducer {
    fun reduce(panel: CalendarPanel, action: CalendarPanelAction): CalendarPanel = when (action) {
        is CalendarPanelResult.Loaded -> panel.copy(section = action.section, directMode = action.directMode, setting = action.setting)
        is CalendarPanelResult.ShowWarning -> if (panel.working == null) panel.copy(warning = action.warning, note = null) else panel
        is CalendarPanelResult.Started -> if (panel.working == null) panel.copy(working = action.work, note = null) else panel
        is CalendarPanelResult.Launch -> panel.copy(launch = action.launch)
        is CalendarPanelResult.Done -> panel.copy(working = null, launch = null, note = doneNote(panel, action))
        is CalendarPanelEvent -> event(panel, action)
    }

    private fun event(panel: CalendarPanel, event: CalendarPanelEvent): CalendarPanel = when (event) {
        is CalendarPanelEvent.Ask -> panel
        CalendarPanelEvent.Continue -> panel.warning?.let { panel.copy(warning = null, working = it.work, note = null) } ?: panel
        CalendarPanelEvent.CancelWarning -> panel.copy(
            warning = null,
            note = if (panel.warning?.work == CalendarWork.UPDATE && panel.section?.updateWaiting != true) {
                CalendarNote(CalendarNote.Kind.NOT_UPDATED)
            } else {
                panel.note
            },
        )
        is CalendarPanelEvent.Launched -> launched(panel, event.ok)
        CalendarPanelEvent.DismissNote -> panel.copy(note = null)
    }

    /** A hand-off that launched waits for its record; a share or a view is done once the other app opened. */
    private fun launched(panel: CalendarPanel, ok: Boolean): CalendarPanel {
        val launch = panel.launch ?: return panel
        return when {
            !ok -> panel.copy(launch = null, working = null, note = CalendarNote(noAppNote(launch)))
            launch is CalendarLaunch.HandOff -> panel.copy(launch = null)
            else -> panel.copy(launch = null, working = null)
        }
    }

    /** What to say when no app took [launch]. */
    fun noAppNote(launch: CalendarLaunch): CalendarNote.Kind = when (launch) {
        is CalendarLaunch.HandOff -> CalendarNote.Kind.NO_CALENDAR_APP
        is CalendarLaunch.Share -> CalendarNote.Kind.NO_APP_FOR_FILE
        is CalendarLaunch.ViewEvent -> CalendarNote.Kind.DELETE_IN_CALENDAR_APP
    }

    private fun doneNote(panel: CalendarPanel, done: CalendarPanelResult.Done): CalendarNote? {
        if (done.work == CalendarWork.SHARE && done.outcome == null) return CalendarNote(CalendarNote.Kind.EXPORT_FAILED)
        return noteOf(done.outcome, stillInCalendar = panel.section?.kind == CalendarSection.Kind.STILL_IN_CALENDAR)
    }

    /**
     * The line an outcome leaves under the section; null when there is nothing to say. [stillInCalendar]: the event came
     * back in the calendar, so a refused write ([CalendarOutcome.Busy]) means it has to be removed there first.
     */
    fun noteOf(outcome: CalendarOutcome?, stillInCalendar: Boolean = false): CalendarNote? = when (outcome) {
        null, CalendarOutcome.Failed -> CalendarNote(CalendarNote.Kind.FAILED)
        is CalendarOutcome.Removed -> removed(outcome)
        is CalendarOutcome.NotReady -> CalendarNote(gateNote(outcome.gate))
        CalendarOutcome.NeedsConfirmation -> CalendarNote(CalendarNote.Kind.TEXT_CHANGED)
        CalendarOutcome.Busy -> CalendarNote(if (stillInCalendar) CalendarNote.Kind.REMOVE_FIRST else CalendarNote.Kind.BUSY)
        CalendarOutcome.Done, CalendarOutcome.NotFound, CalendarOutcome.Locked -> null
    }

    /** One line per removal, the one that matters most first: not done, came back, copies left, then waiting for sync. */
    private fun removed(outcome: CalendarOutcome.Removed): CalendarNote? = when {
        outcome.failed > 0 -> CalendarNote(CalendarNote.Kind.REMOVAL_PENDING)
        outcome.stillThere > 0 -> CalendarNote(CalendarNote.Kind.CAME_BACK)
        outcome.extraCopies > 0 -> CalendarNote(CalendarNote.Kind.COPIES_LEFT, outcome.extraCopies)
        outcome.waiting > 0 -> CalendarNote(CalendarNote.Kind.WAITING_FOR_SYNC)
        else -> null
    }

    fun gateNote(gate: DirectGate): CalendarNote.Kind = when (gate) {
        DirectGate.OPEN, DirectGate.DIRECT_OFF -> CalendarNote.Kind.UPDATES_OFF
        DirectGate.ACCESS_OFF -> CalendarNote.Kind.ACCESS_OFF
        DirectGate.NO_PROVIDER -> CalendarNote.Kind.NO_STORAGE
        DirectGate.NO_CALENDAR, DirectGate.CALENDAR_CHANGED -> CalendarNote.Kind.CHOOSE_CALENDAR
    }
}
