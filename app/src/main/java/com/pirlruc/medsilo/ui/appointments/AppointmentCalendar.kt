package com.pirlruc.medsilo.ui.appointments

import com.pirlruc.medsilo.domain.appointment.CalendarBadge
import com.pirlruc.medsilo.domain.appointment.CalendarSection
import com.pirlruc.medsilo.domain.appointment.DirectGate
import com.pirlruc.medsilo.domain.appointment.EventLabels
import com.pirlruc.medsilo.export.ExportFiles
import kotlinx.coroutines.flow.Flow

/** What a calendar operation came to, as the screens see it. It names no event, calendar or account. */
sealed interface CalendarOutcome {
    /** The operation ran, or there was nothing to do. */
    data object Done : CalendarOutcome

    /**
     * The removal ran. [failed] 1: it stays pending. [extraCopies] were left alone. With [failed] 0, [waiting] 1 means the
     * calendar has not synced the delete yet and [stillThere] 1 means the event is live in the calendar (it came back).
     * All three 0 means the event is confirmed gone.
     */
    data class Removed(val extraCopies: Int, val failed: Int, val waiting: Int = 0, val stillThere: Int = 0) : CalendarOutcome

    /** No provider call was made, for [gate]'s reason. */
    data class NotReady(val gate: DirectGate) : CalendarOutcome

    /** The shared text is not what the person accepted; show the warning again. */
    data object NeedsConfirmation : CalendarOutcome

    /** No such appointment, link or calendar. */
    data object NotFound : CalendarOutcome

    /** Another operation owns this link, or the writer is paused for a delete. */
    data object Busy : CalendarOutcome

    /** A provider call did not run. */
    data object Failed : CalendarOutcome

    /** The records locked; whatever was half done is finished by the next reconcile. */
    data object Locked : CalendarOutcome
}

/** What making the `.ics` file came to. */
sealed interface ShareResult {
    /** The file is written. */
    data class Made(val export: ExportFiles.Export) : ShareResult

    /** The text is not what the person accepted (for example the device language changed); show the warning again. */
    data object TextChanged : ShareResult

    /** No file was made and none is left: the appointment is gone or cancelled, the write failed, or the session ended. */
    data object Failed : ShareResult
}

/** One calendar the picker offers: a visible calendar this phone can fully manage. [onPhoneOnly] is a `LOCAL` calendar that never syncs. */
data class CalendarChoice(val id: Long, val displayName: String, val accountName: String, val onPhoneOnly: Boolean, val fingerprint: String)

/**
 * This person's calendar setting as the screens show it. [fingerprint] is the identity of the chosen calendar when it was
 * picked; a listed calendar with the same id and another fingerprint is not the same calendar any more.
 */
data class CalendarSettingView(
    val directEnabled: Boolean = false,
    val calendarId: Long? = null,
    val displayName: String? = null,
    val accountName: String? = null,
    val onPhoneOnly: Boolean = false,
    val fingerprint: String? = null,
)

/**
 * What "Remove all calendar events for this person" did. [notReady] events were left because the calendar was out of
 * reach; [updatesOff] were left because this person's "Keep calendar events up to date" is off (no provider call is made).
 */
data class RemoveAllReport(
    val removed: Int,
    val failed: Int,
    val extraCopies: Int,
    val notReady: Int,
    val updatesOff: Int = 0,
    /** Events deleted here that the calendar has not synced yet (still tracked; they finish by themselves). */
    val waiting: Int = 0,
    /** Events that came back in the calendar after MedSilo deleted them. */
    val stillThere: Int = 0,
) {
    val hasProblems: Boolean get() = failed > 0 || extraCopies > 0 || notReady > 0 || updatesOff > 0 || waiting > 0 || stillThere > 0
}

/**
 * An event of a deleted appointment whose removal is not confirmed. [key] identifies it for [AppointmentCalendar.tryAgainLeftover];
 * [eventId] is the provider's `_id` for "Open in calendar" (null when never read). [stillThere] false means waiting for sync.
 */
data class LeftoverView(
    val key: String,
    val eventId: Long?,
    val startMs: Long?,
    val allDay: Boolean,
    val timezone: String?,
    val stillThere: Boolean,
)

/** How an appointment delete went. [CALENDAR_BLOCKED] means MedSilo's event could not be removed, so nothing was deleted. */
enum class DeleteOutcome { DELETED, MISSING, CALENDAR_BLOCKED, NOT_DONE }

/**
 * The calendar side of one person's appointments, for the screens. The production one forwards to the session's calendar
 * writer, so every write is serialised there and runs only in direct mode with consented text; tests pass fakes. Nothing
 * here takes or returns a person's name.
 */
interface AppointmentCalendar {
    /** The default title and the provider prefix, in the device language. */
    fun labels(): EventLabels

    /** The detail's calendar section for [appointmentId]; null while the appointment does not exist. */
    fun observeSection(appointmentId: String): Flow<CalendarSection?>

    /** This person's setting. */
    fun observeSetting(): Flow<CalendarSettingView>

    /** True when the phone has calendar storage. Ask only after the permission was granted. */
    suspend fun providerAvailable(): Boolean

    /** The calendars the picker offers; empty without the permission. */
    suspend fun ownedCalendars(): List<CalendarChoice>

    /** Finishes pending work and flags what changed in the calendar. Direct mode only; otherwise nothing happens. */
    suspend fun reconcile(appointmentId: String): CalendarOutcome

    /** The list's calendar badge for each appointment id that has a link. */
    fun observeBadges(): Flow<Map<String, CalendarBadge>>

    /**
     * When the list opens, in direct mode only: reconciles every appointment whose event MedSilo may hold, one at a time,
     * through the same writer path as the detail, so a list and a detail opening together never write twice. Returns how
     * many were visited; 0 outside direct mode.
     */
    suspend fun reconcileOpen(): Int

    /** Adds the event in direct mode with the text whose hash the person accepted. */
    suspend fun add(appointmentId: String, acceptedHash: String): CalendarOutcome

    /** Records that the calendar app was opened with the event (hand-off). */
    suspend fun markHandedOff(appointmentId: String, acceptedHash: String): CalendarOutcome

    /** After a save: pushes a time-only change, or answers [CalendarOutcome.NeedsConfirmation] for a text change. */
    suspend fun onSaved(appointmentId: String): CalendarOutcome

    /** Pushes the changed text the person accepted. */
    suspend fun confirmUpdate(appointmentId: String, acceptedHash: String): CalendarOutcome

    /**
     * A pending add whose text changed before it reached the calendar: removes whatever of it may be there, then adds the
     * event again with the text the person just accepted.
     */
    suspend fun confirmPending(appointmentId: String, acceptedHash: String): CalendarOutcome

    /** Removes the event and its exact copies; anything else is left and counted. */
    suspend fun remove(appointmentId: String): CalendarOutcome

    /** "Try again" for an event in `STILL_IN_CALENDAR`: one more delete. */
    suspend fun tryAgain(appointmentId: String): CalendarOutcome

    /** Events of deleted appointments whose removal is not confirmed, still tracked. */
    fun observeLeftovers(): Flow<List<LeftoverView>>

    /** "Try again" for the leftover [key] of [observeLeftovers]. */
    suspend fun tryAgainLeftover(key: String): CalendarOutcome

    /** Turns "Keep calendar events up to date" on or off for this person. */
    suspend fun setDirectEnabled(on: Boolean): CalendarOutcome

    /** Makes calendar [calendarId] the target of new events. */
    suspend fun chooseCalendar(calendarId: Long): CalendarOutcome

    /** Removes every event MedSilo keeps for this person. */
    suspend fun removeAll(): RemoveAllReport

    /**
     * Writes the `.ics` file of [appointmentId] after the person accepted the warning for the text that hashes to
     * [acceptedHash]; the file is made only for that text ([ShareResult.TextChanged] otherwise).
     */
    suspend fun exportIcs(appointmentId: String, acceptedHash: String): ShareResult
}
