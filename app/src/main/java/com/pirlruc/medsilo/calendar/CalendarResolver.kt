package com.pirlruc.medsilo.calendar

import com.pirlruc.medsilo.data.local.AppointmentEventEntity
import com.pirlruc.medsilo.data.local.CalendarLinkMapper
import com.pirlruc.medsilo.domain.appointment.Appointment
import com.pirlruc.medsilo.domain.appointment.AppointmentTimes
import com.pirlruc.medsilo.domain.appointment.CalendarLink
import com.pirlruc.medsilo.domain.appointment.CalendarPlan
import com.pirlruc.medsilo.domain.appointment.EventMeta
import com.pirlruc.medsilo.domain.appointment.EventRow
import com.pirlruc.medsilo.domain.appointment.LinkState
import com.pirlruc.medsilo.domain.appointment.Notices

/** A linked event that now sits in another calendar the person owns. [fingerprint] is null when that calendar has none. */
internal data class MovedTo(val calendarId: Long, val fingerprint: String?)

/**
 * Where a link's event was found. [row] is null when it is gone; [extraCopies] are rows with our hidden id that were left
 * alone (and [sawOurs] says there were any). [viaSync] means the event was found by its sync id.
 */
internal data class Resolution(
    val row: EventRow?,
    val extraCopies: Int,
    val viaSync: Boolean = false,
    val moved: MovedTo? = null,
    val sawOurs: Boolean = false,
)

/**
 * Finds a link's event again: by `_id` and hidden id, then by sync id behind the link's own fingerprint, then by hidden id
 * (current and retired) under the adoption rule. Exact copies are deleted by the deletion rule; everything else is left.
 * It never updates the database; it returns what the writer should store.
 */
internal class CalendarResolver(private val port: CalendarPort) {
    /**
     * Identity resolution: `_id` with hidden id, then sync id behind the fingerprint (it finds a row whose hidden id the
     * server rewrote, if the sync id was recorded), then hidden id under the adoption rule. When none matches the link is
     * `GONE`, which means "MedSilo can't find it", not "removed". There is no search by time or text (owner decision 18),
     * and a row with a matching `_id` but another hidden id is never adopted.
     */
    fun resolve(link: CalendarLink): Resolution {
        val direct = byId(link)?.let { Resolution(it, 0) } ?: bySync(link)?.let { Resolution(it, 0, viaSync = true) }
        return if (direct?.row != null) merge(link, direct) else adoptByUid(link, allowMove = true)
    }

    /** A pending insert's recovery: adopt only a row that equals what was intended, in the same calendar. */
    fun adopt(link: CalendarLink): Resolution = adoptByUid(link, allowMove = false)

    private fun byId(link: CalendarLink): EventRow? {
        val id = link.eventId
        val uid = link.eventUid
        return if (id != null && uid != null) port.readOwn(id, uid) else null
    }

    private fun bySync(link: CalendarLink): EventRow? {
        val sync = link.syncId
        val calendar = link.calendarId
        if (sync == null || calendar == null || !CalendarReaper.fingerprintMatches(port, link)) return null
        return port.findBySyncId(sync, calendar) { true }.minByOrNull { it.meta.eventId }
    }

    /** Deletes the exact copies of a found row and counts the others, then notes a move to another owned calendar. */
    private fun merge(link: CalendarLink, found: Resolution): Resolution {
        val row = checkNotNull(found.row)
        val plan = CalendarPlan.planCopies(link, row.meta.eventId, foundByUid(link))
        deleteAll(plan.delete)
        return found.copy(extraCopies = plan.extraCopies, moved = movedTo(link, row), sawOurs = true)
    }

    private fun adoptByUid(link: CalendarLink, allowMove: Boolean): Resolution {
        val found = foundByUid(link)
        if (found.isEmpty()) return Resolution(null, 0)
        val owned = if (allowMove) port.ownedCalendars().map { it.id }.toSet() else emptySet()
        val plan = CalendarPlan.planAdoption(link, found, owned)
        deleteAll(plan.delete)
        val chosen = plan.adopt
        return Resolution(
            chosen,
            plan.extraCopies,
            moved = chosen?.let {
                movedTo(link, it)
            },
            sawOurs = found.any { link.carries(it.meta.eventUid) },
        )
    }

    private fun foundByUid(link: CalendarLink): List<EventRow> = link.allUids.flatMap { port.findOwn(it, CalendarPlan.wantsText(link)) }

    private fun deleteAll(rows: List<EventMeta>) {
        rows.forEach { meta -> port.deleteExact(meta) }
    }

    /** The calendar the row moved to, when it left the link's calendar for another one the person owns. */
    private fun movedTo(link: CalendarLink, row: EventRow): MovedTo? {
        val written = link.written ?: return null
        val target = row.meta.calendarId
        if (!CalendarPlan.moved(written, row.meta) || target !in port.ownedCalendars().map { it.id }) return null
        return MovedTo(target, port.calendarFingerprint(target))
    }

    /** Updates the event: by sync id when it was found that way, otherwise by `_id` and the hidden id the row carries. */
    fun update(resolution: Resolution, link: CalendarLink, fields: EventFields): Int {
        val row = checkNotNull(resolution.row)
        val sync = row.meta.syncId ?: link.syncId
        val calendar = resolution.moved?.calendarId ?: row.meta.calendarId
        return if (resolution.viaSync && sync != null) {
            port.updateBySyncId(sync, calendar, fields)
        } else {
            port.updateOwn(row.meta.eventId, row.meta.eventUid ?: checkNotNull(link.eventUid), fields)
        }
    }

    /** [entity] pointing at the row [resolution] found: its id, sync id, hidden id and, after a move, its calendar. */
    fun linkedTo(entity: AppointmentEventEntity, resolution: Resolution): AppointmentEventEntity {
        val row = checkNotNull(resolution.row)
        val uid = row.meta.eventUid ?: entity.eventUid
        val link = checkNotNull(CalendarLinkMapper.toDomain(entity))
        val moved = resolution.moved
        return entity.copy(
            eventId = row.meta.eventId,
            eventUid = uid,
            retiredEventUids = CalendarLinkMapper.retired(link.allUids.filter { it != uid }),
            syncId = row.meta.syncId ?: entity.syncId,
            calendarId = moved?.calendarId ?: entity.calendarId,
            calendarFingerprint = if (moved != null) moved.fingerprint else entity.calendarFingerprint,
        )
    }

    /**
     * The `LINKED` row after a reconcile: the row's identity, and the notices for what the read-back shows. A difference in
     * the calendar app is flagged (never copied in); a start that moved with the zone's rules is flagged; extra copies are flagged.
     */
    fun flagged(
        entity: AppointmentEventEntity,
        link: CalendarLink,
        resolution: Resolution,
        appointment: Appointment,
        now: Long,
    ): AppointmentEventEntity {
        val row = checkNotNull(resolution.row)
        val written = link.written
        val away = written != null && CalendarPlan.moved(written, row.meta) && resolution.moved == null
        val changed = written != null && (away || CalendarPlan.changedInCalendar(written, row))
        val zone = written != null &&
            CalendarPlan.zoneRulesChanged(
                written,
                link.writtenRevision,
                appointment.revision,
                AppointmentTimes.resolve(appointment.time).startUtcMs,
            )
        var notices = Notices.put(entity.notices, Notices.CHANGED_IN_CALENDAR, changed)
        notices = Notices.put(notices, Notices.ZONE_RULES_CHANGED, zone)
        notices = Notices.put(notices, Notices.EXTRA_COPY, resolution.extraCopies > 0)
        val next = linkedTo(entity, resolution).copy(notices = notices)
        return if (next == entity) entity else next.copy(changedAt = now)
    }

    /** A pending insert that found its event: `LINKED` on the adopted row, with extra copies flagged. */
    fun adopted(entity: AppointmentEventEntity, resolution: Resolution, now: Long): AppointmentEventEntity {
        val row = checkNotNull(resolution.row)
        val base = linkedTo(entity, resolution).copy(state = LinkState.LINKED.code)
        val revision = checkNotNull(entity.writtenRevision)
        return CalendarRows.written(base, row, revision, now).copy(
            notices = Notices.put(
                base.notices,
                Notices.EXTRA_COPY,
                resolution.extraCopies > 0,
            ),
        )
    }

    /** The link after its event was not found: `GONE`, with the extra-copy notice when rows with our hidden id were left alone. */
    fun gone(entity: AppointmentEventEntity, extraCopies: Int, now: Long): AppointmentEventEntity = entity.copy(
        state = LinkState.GONE.code,
        notices = Notices.put(entity.notices, Notices.EXTRA_COPY, extraCopies > 0),
        changedAt = now,
    )
}
