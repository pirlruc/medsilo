package com.pirlruc.medsilo.calendar

import com.pirlruc.medsilo.domain.appointment.DirectGate

/** The outcome of one calendar writer operation. Nothing in it names an event, a calendar or an account. */
internal sealed interface CalendarResult {
    /** The operation ran, or there was nothing to do. */
    data object Done : CalendarResult

    /**
     * The removal ran. [failed] 1 means a provider call failed and the removal stays pending. [extraCopies] were left alone.
     * With [failed] 0 and both [waiting] and [stillThere] 0 the event is confirmed gone. [waiting] 1: the calendar has not
     * synced the delete yet. [stillThere] 1: the event is live in the calendar (it came back, or the delete did not take).
     */
    data class Removed(val extraCopies: Int, val failed: Int, val waiting: Int = 0, val stillThere: Int = 0) : CalendarResult

    /**
     * The appointment was deleted; [extraCopies] events with its hidden id were left in the calendar. [leftover] means the
     * event's removal was not confirmed, so its identity moved to `calendar_leftover` and is still tracked.
     */
    data class Deleted(val extraCopies: Int, val leftover: Boolean = false) : CalendarResult

    /** The gate is closed, so no provider call was made. */
    data class NotReady(val gate: DirectGate) : CalendarResult

    /** The shared text is not the text the person accepted. Show the warning, then call again with the new hash. */
    data object NeedsConfirmation : CalendarResult

    /** There is no such appointment, link or calendar. */
    data object NotFound : CalendarResult

    /** Another operation owns this link, or its state does not allow this operation. */
    data object Busy : CalendarResult

    /** A provider call did not run. */
    data class Failed(val kind: CalendarPortException.Kind) : CalendarResult

    /** A lock, eviction or person switch ended the work; whatever was half done is finished by the next reconcile. */
    data object Locked : CalendarResult

    /** The writer is quiesced for a person delete and refuses new work. */
    data object Quiesced : CalendarResult
}

/**
 * Held while the writer of the open person refuses new work, so no insert can land between the cleanup's read and the
 * delete. [resume] lets the writer work again; it does nothing once the session has closed, because the writer is gone then.
 */
class QuiesceToken internal constructor(private val onResume: () -> Unit) {
    /** Lets the writer accept work again. Safe to call more than once. */
    fun resume() {
        onResume()
    }
}
