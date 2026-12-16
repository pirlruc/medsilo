package com.pirlruc.medsilo.calendar

import com.pirlruc.medsilo.domain.appointment.CalendarLink
import com.pirlruc.medsilo.domain.appointment.CalendarPlan

/** What removing one link's events did: provider rows deleted, a failure (a provider call that threw), and rows left alone. */
internal data class ReapResult(val removed: Int, val failed: Int, val extraCopies: Int)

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

    /**
     * Deletes the link's own event, then every exact copy of what it wrote that carries one of its hidden ids. The own
     * event is `_id` plus hidden id, or, when that finds nothing, its sync id behind [fingerprintMatches]. A copy that
     * differs in anything is left and counted. A provider failure stops the link and counts once; it never throws.
     */
    fun remove(port: CalendarPort, link: CalendarLink): ReapResult {
        var removed = 0
        return try {
            removed += deleteLinked(port, link)
            val found = link.allUids.flatMap { port.findOwn(it, CalendarPlan.wantsText(link)) }
            val plan = CalendarPlan.planCopies(link, keepId = null, found = found)
            plan.delete.forEach { meta -> removed += meta.eventUid?.let { port.deleteOwn(meta.eventId, it) } ?: 0 }
            ReapResult(removed, 0, plan.extraCopies)
        } catch (_: CalendarPortException) {
            ReapResult(removed, 1, 0)
        }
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
