package com.pirlruc.medsilo.calendar

import com.pirlruc.medsilo.domain.appointment.CalendarLink
import com.pirlruc.medsilo.domain.appointment.CalendarPlan
import com.pirlruc.medsilo.domain.appointment.EventRow
import com.pirlruc.medsilo.domain.appointment.LinkState
import com.pirlruc.medsilo.domain.appointment.Presence

/**
 * What removing one link's events did. [removed] counts provider rows deleted, and only when a probe that also sees
 * soft-deleted rows then found nothing. [failed] is a provider call that threw; [extraCopies] are rows left alone.
 * [presence] is what the probe found (null after a failure) and [syncId] the sync id it saw, to be recorded.
 */
internal data class ReapResult(
    val removed: Int,
    val failed: Int,
    val extraCopies: Int,
    val presence: Presence? = null,
    val syncId: String? = null,
) {
    /** 1 when the delete is done locally but the calendar has not synced it yet. */
    val waiting: Int
        get() = if (presence == Presence.SOFT_DELETED) 1 else 0

    /** 1 when the event is live in the calendar after the delete (it came back, or the delete did not take). */
    val stillThere: Int
        get() = if (presence == Presence.LIVE_EXACT || presence == Presence.LIVE_CHANGED) 1 else 0
}

/** What one probe saw: the [presence] of a link's event, deleted rows included, and the sync id the provider reports. */
internal data class ProbeResult(val presence: Presence, val syncId: String?)

/** Everything that deletes provider rows goes through here, so there is one deletion rule (see [CalendarPlan]). */
internal object CalendarReaper {
    /**
     * True when calendar [CalendarLink.calendarId] is still the calendar the link was made in: its fingerprint equals the
     * link's own. Only then may a sync id be used, because a sync id is meaningful only inside its calendar.
     */
    fun fingerprintMatches(port: CalendarPort, link: CalendarLink): Boolean {
        val calendar = link.calendarId
        val print = link.fingerprint
        return calendar != null && print != null && port.calendarFingerprint(calendar) == print
    }

    /** What [delete] did: rows deleted, and rows with our hidden id that differ and were left. */
    data class Deleted(val count: Int, val extraCopies: Int)

    /**
     * Deletes the link's own event, then every exact copy of what it wrote that carries one of its hidden ids. The own
     * event is `_id` plus hidden id, or, when that finds nothing, its sync id behind [fingerprintMatches]. A copy that
     * differs in anything is left and counted. May throw [CalendarPortException]. It does not probe: [settled] does.
     */
    fun delete(port: CalendarPort, link: CalendarLink): Deleted {
        var deleted = deleteLinked(port, link)
        val found = link.allUids.flatMap { port.findOwn(it, CalendarPlan.wantsText(link)) }
        val plan = CalendarPlan.planCopies(link, keepId = null, found = found)
        plan.delete.forEach { meta -> deleted += port.deleteExact(meta) }
        return Deleted(deleted, plan.extraCopies)
    }

    /** The result of a [delete] followed by a [probe]: the rows deleted count as removed only when the probe found nothing. */
    fun settled(done: Deleted, seen: ProbeResult): ReapResult =
        ReapResult(if (seen.presence == Presence.ABSENT) done.count else 0, 0, done.extraCopies, seen.presence, seen.syncId)

    /**
     * [delete] then [probe]; a link already `STILL_IN_CALENDAR` is only probed and gets no provider write, so a row the
     * person edited after it came back is never deleted by a cleanup. A probe that finds it gone counts it removed.
     * A provider failure stops the link and counts once; it never throws.
     */
    fun remove(port: CalendarPort, link: CalendarLink): ReapResult = try {
        if (link.state == LinkState.STILL_IN_CALENDAR) {
            val seen = probe(port, link)
            settled(Deleted(if (seen.presence == Presence.ABSENT) 1 else 0, 0), seen)
        } else {
            settled(delete(port, link), probe(port, link))
        }
    } catch (_: CalendarPortException) {
        ReapResult(0, 1, 0)
    }

    /**
     * Looks for the link's event **including soft-deleted rows**: by `_id` and hidden id, by sync id behind
     * [fingerprintMatches], and for exact copies by hidden id. It writes nothing. May throw [CalendarPortException].
     */
    fun probe(port: CalendarPort, link: CalendarLink): ProbeResult {
        val want = CalendarPlan.wantsText(link)
        val linked = mutableListOf<EventRow>()
        val eventId = link.eventId
        val uid = link.eventUid
        if (eventId != null && uid != null) port.probeOwn(eventId, uid, want)?.let { linked += it }
        val syncId = link.syncId
        val calendar = link.calendarId
        if (syncId != null && calendar != null && fingerprintMatches(port, link)) linked += port.probeBySyncId(syncId, calendar, want)
        val copies = link.allUids.flatMap { port.probeByUid(it, want) }
        val seen = linked.firstNotNullOfOrNull { it.meta.syncId } ?: link.syncId
        return ProbeResult(CalendarPlan.presence(link, linked, copies), seen)
    }

    private fun deleteLinked(port: CalendarPort, link: CalendarLink): Int {
        val eventId = link.eventId
        val uid = link.eventUid
        val byId = if (eventId != null && uid != null) port.deleteOwn(eventId, uid) else 0
        val syncId = link.syncId
        val calendar = link.calendarId
        return if (byId == 0 && syncId != null && calendar != null && fingerprintMatches(port, link)) {
            port.deleteBySyncId(syncId, calendar)
        } else {
            byId
        }
    }
}
