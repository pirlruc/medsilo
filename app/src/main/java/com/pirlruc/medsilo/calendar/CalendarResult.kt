package com.pirlruc.medsilo.calendar

import com.pirlruc.medsilo.domain.appointment.DirectGate

/** The outcome of one calendar writer operation. Nothing in it names an event, a calendar or an account. */
internal sealed interface CalendarResult {
    /** The operation ran, or there was nothing to do. */
    data object Done : CalendarResult

    /** The event was removed ([failed] 0), or a provider call failed and the removal stays pending ([failed] 1). [extraCopies] were left alone. */
    data class Removed(val extraCopies: Int, val failed: Int) : CalendarResult

    /** The appointment was deleted; [extraCopies] events with its hidden id were left in the calendar. */
    data class Deleted(val extraCopies: Int) : CalendarResult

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
