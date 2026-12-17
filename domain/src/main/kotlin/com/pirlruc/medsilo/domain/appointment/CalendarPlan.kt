package com.pirlruc.medsilo.domain.appointment

/** What the provider reports about one event, without any text. [timezone] is `eventTimezone`. */
data class EventMeta(
    val eventId: Long,
    val calendarId: Long,
    val eventUid: String?,
    val syncId: String?,
    val startMs: Long,
    val endMs: Long,
    val allDay: Boolean,
    val timezone: String?,
    /** The provider's `deleted` flag. Reads that filter on `deleted = 0` always report false; only the probe sees true. */
    val deleted: Boolean = false,
)

/** An [EventMeta] and, when it was read, the [EventHash] of the row's text. Text is read only after the metadata matched. */
data class EventRow(val meta: EventMeta, val textHash: String?)

/** What to do with provider rows other than the linked one: the rows to delete and how many were left alone. */
data class RemovalPlan(val delete: List<EventMeta>, val extraCopies: Int)

/** Which row to adopt, which exact copies to delete and how many rows with our hidden id were left alone. */
data class AdoptionPlan(val adopt: EventRow?, val delete: List<EventMeta>, val extraCopies: Int)

/** Whether a change of the shared text may be pushed. */
enum class PushDecision {
    /** Only times (or nothing shared) changed: push without a warning. */
    AUTOMATIC,

    /** The shared text, or whether a reminder is set, changed: wait for the person to confirm the warning. */
    CONFIRM,
}

/** What reconcile does for a link, given the gate. */
enum class ReconcileStep {
    /** No provider call. */
    NOTHING,

    /** Look for the event by its hidden id and adopt it, or insert it once. */
    FINISH_INSERT,

    /** The text changed since it was consented to: do not insert. The detail asks the person to confirm. */
    CONFIRM_TEXT,

    /** Probe for the event, deleted rows included, and let [CalendarPlan.afterProbe] decide: forget, wait, delete again or give up. */
    CHECK_DELETE,

    /** Find the event again (by id, sync id or hidden id), compare it with what was written and merge exact copies. */
    RESOLVE,
}

/** What a probe that also sees soft-deleted rows found for one link. */
enum class Presence {
    /** No linked row (by `_id` and hidden id, or by sync id) and no exact copy, whatever the `deleted` flag. */
    ABSENT,

    /** Every matching row has `deleted = 1`: the calendar still has to sync the delete. */
    SOFT_DELETED,

    /** A matching row is live and equals what MedSilo wrote. */
    LIVE_EXACT,

    /** A linked row is live and differs from what MedSilo wrote: the person edited it. */
    LIVE_CHANGED,
}

/** What the writer does after a probe of a link that was removed. */
enum class ProbeStep {
    /** Delete the link (or leftover) row: the event is confirmed gone. */
    FORGET,

    /** Write nothing; the calendar still has to sync the delete. */
    WAIT,

    /** Commit one more delete try, then delete by the one rule. */
    DELETE,

    /** Move to [LinkState.STILL_IN_CALENDAR]; no write. */
    STUCK,

    /** As [STUCK], and flag [Notices.CHANGED_IN_CALENDAR]: a row the person edited is never deleted by a retry. */
    STUCK_CHANGED,

    /** Nothing changes. */
    NOTHING,
}

/**
 * The one rule for touching a provider row, used by merge, Remove, reconcile, delete and the person cleanup. A row may be
 * deleted only if it is the linked row (found by its `_id` and hidden id, or by its sync id behind the link's own
 * fingerprint), or it carries our current or a retired hidden id and equals every value MedSilo wrote: calendar, start,
 * end, all-day, time zone and text hash. Anything else is never touched; it is counted as an extra copy.
 *
 * Adoption follows the same equality, with one exception: a linked event may have moved to another calendar the person owns.
 */
object CalendarPlan {
    /** Most deletes of one removal round. A removal that comes back after this many is [LinkState.STILL_IN_CALENDAR]. */
    const val MAX_TRIES: Int = 2

    /** True when [meta] equals [written] in calendar, start, end, all-day and time zone. */
    fun metaMatches(written: WrittenValues, meta: EventMeta): Boolean = meta.calendarId == written.calendarId &&
        timesMatch(written, meta)

    private fun timesMatch(written: WrittenValues, meta: EventMeta): Boolean = meta.startMs == written.startMs &&
        meta.endMs == written.endMs &&
        meta.allDay == written.allDay &&
        meta.timezone == written.timezone

    /** True when [row] equals everything in [written], text included. A row whose text was not read is never exact. */
    fun isExactCopy(written: WrittenValues, row: EventRow): Boolean = metaMatches(written, row.meta) && row.textHash == written.textHash

    /** The test the provider adapter runs before it reads any text: only a row whose metadata matches [link]'s values. */
    fun wantsText(link: CalendarLink): (EventMeta) -> Boolean = { meta -> link.written?.let { metaMatches(it, meta) } == true }

    /**
     * The other rows to delete besides the one that is kept, and how many were left. [keepId] is the `_id` of the row
     * resolved as ours (it is never deleted here), or null when nothing is kept, as at Remove. Of [found] (rows with one of
     * our hidden ids) only exact copies of the link's written values are deleted; the rest are counted. A row without one
     * of our hidden ids is ignored entirely.
     */
    fun planCopies(link: CalendarLink, keepId: Long?, found: List<EventRow>): RemovalPlan {
        val written = link.written
        val ours = found.filter { link.carries(it.meta.eventUid) && it.meta.eventId != keepId }.distinctBy { it.meta.eventId }
        val exact = ours.filter { written != null && isExactCopy(written, it) }
        return RemovalPlan(exact.map { it.meta }, ours.size - exact.size)
    }

    /**
     * Which of [found] to adopt as the link's event. Only a row with our hidden id that equals the link's written values is
     * adopted; a linked event that moved to another calendar in [ownedCalendars] is adopted too. The current id wins, then
     * the lowest `_id`. Other exact copies are deleted; every remaining row is counted and left alone.
     */
    fun planAdoption(link: CalendarLink, found: List<EventRow>, ownedCalendars: Set<Long>): AdoptionPlan {
        val written = link.written
        val ours = found.filter { link.carries(it.meta.eventUid) }.distinctBy { it.meta.eventId }
        val chosen = ours.filter { written != null && adoptable(link, written, it, ownedCalendars) }
            .minWithOrNull(compareBy({ if (it.meta.eventUid == link.eventUid) 0 else 1 }, { it.meta.eventId }))
        val exact = ours.filter { it !== chosen && written != null && isExactCopy(written, it) }
        return AdoptionPlan(chosen, exact.map { it.meta }, ours.size - exact.size - (if (chosen == null) 0 else 1))
    }

    private fun adoptable(link: CalendarLink, written: WrittenValues, row: EventRow, owned: Set<Long>): Boolean {
        if (isExactCopy(written, row)) return true
        val moved = link.state == LinkState.LINKED && row.meta.calendarId != written.calendarId && row.meta.calendarId in owned
        return moved && timesMatch(written, row.meta) && row.textHash == written.textHash
    }

    /** True when the row differs from what was written in any value but its calendar (which [moved] reports). */
    fun changedInCalendar(written: WrittenValues, row: EventRow): Boolean =
        !timesMatch(written, row.meta) || row.textHash != written.textHash

    /** True when a linked row sits in another calendar than the one written. */
    fun moved(written: WrittenValues, row: EventMeta): Boolean = row.calendarId != written.calendarId

    /**
     * The `ZONE_RULES_CHANGED` notice: the appointment was not saved since the last write ([writtenRevision] equals
     * [revision]) but its start, resolved now, is not the start that was written.
     */
    fun zoneRulesChanged(written: WrittenValues, writtenRevision: Int?, revision: Int, freshStartMs: Long): Boolean =
        writtenRevision == revision && freshStartMs != written.startMs

    /** A push of [currentTextHash] is automatic only when it equals the consented hash; otherwise it waits for the warning. */
    fun pushDecision(link: CalendarLink, currentTextHash: String): PushDecision =
        if (link.consentedTextHash == currentTextHash) PushDecision.AUTOMATIC else PushDecision.CONFIRM

    /**
     * What a probe of [link] found. [linked] are the rows reached through the link's own ids (`_id` and hidden id, sync id);
     * [copies] are rows with one of its hidden ids. A live copy counts only when it equals what was written; a soft-deleted
     * copy counts when its metadata equals it (its text is never read). Copies that differ never keep a link alive.
     */
    fun presence(link: CalendarLink, linked: List<EventRow>, copies: List<EventRow>): Presence {
        val written = link.written
        val relevant = copies.filter { link.carries(it.meta.eventUid) && copyCounts(written, it) }
        val all = (linked + relevant).distinctBy { it.meta.eventId }
        val changed = linked.any { !it.meta.deleted && (written == null || !isExactCopy(written, it)) }
        return when {
            changed -> Presence.LIVE_CHANGED
            all.any { !it.meta.deleted } -> Presence.LIVE_EXACT
            all.isNotEmpty() -> Presence.SOFT_DELETED
            else -> Presence.ABSENT
        }
    }

    private fun copyCounts(written: WrittenValues?, row: EventRow): Boolean = written != null &&
        if (row.meta.deleted) metaMatches(written, row.meta) else isExactCopy(written, row)

    /** What to do with a removed [link] after a probe found [presence]. */
    fun afterProbe(link: CalendarLink, presence: Presence): ProbeStep = when (link.state) {
        LinkState.PENDING_DELETE -> afterDelete(link, presence)
        LinkState.STILL_IN_CALENDAR -> if (presence == Presence.ABSENT) ProbeStep.FORGET else ProbeStep.NOTHING
        else -> ProbeStep.NOTHING
    }

    private fun afterDelete(link: CalendarLink, presence: Presence): ProbeStep = when (presence) {
        Presence.ABSENT -> ProbeStep.FORGET
        Presence.SOFT_DELETED -> ProbeStep.WAIT
        Presence.LIVE_CHANGED -> ProbeStep.STUCK_CHANGED
        Presence.LIVE_EXACT -> if (link.deleteTries < MAX_TRIES) ProbeStep.DELETE else ProbeStep.STUCK
    }

    /** What reconcile does for [link]. With the gate closed it never touches the provider. */
    fun reconcileStep(link: CalendarLink, gate: DirectGate, currentTextHash: String): ReconcileStep = when {
        gate != DirectGate.OPEN -> ReconcileStep.NOTHING
        else -> when (link.state) {
            LinkState.HANDED_OFF, LinkState.GONE -> ReconcileStep.NOTHING
            LinkState.PENDING_INSERT ->
                if (pushDecision(link, currentTextHash) == PushDecision.CONFIRM) ReconcileStep.CONFIRM_TEXT else ReconcileStep.FINISH_INSERT
            LinkState.PENDING_DELETE, LinkState.STILL_IN_CALENDAR -> ReconcileStep.CHECK_DELETE
            LinkState.LINKED -> ReconcileStep.RESOLVE
        }
    }
}
