package com.pirlruc.medsilo.calendar

import com.pirlruc.medsilo.domain.appointment.EventHash
import com.pirlruc.medsilo.domain.appointment.EventMeta
import com.pirlruc.medsilo.domain.appointment.EventRow

/**
 * An in-memory calendar provider for the writer tests. It enforces the same selections as the real adapter (an event is
 * reachable only by `_id` with its hidden id, by hidden id, or by sync id inside its calendar) and records every call by
 * name, so a test can prove which calls were made and which text was read.
 */
internal class FakeCalendarPort : CalendarPort {
    /** One event row. [title], [location] and [description] are the text the provider holds. */
    data class Event(
        var id: Long,
        var calendarId: Long,
        var uid: String?,
        var syncId: String? = null,
        var start: Long = 0,
        var end: Long = 0,
        var allDay: Boolean = false,
        var zone: String? = null,
        var title: String? = null,
        var location: String? = null,
        var description: String? = null,
        var reminder: Int? = null,
        /** The provider's `deleted` flag: a synced row is soft-deleted and waits for the sync adapter to purge it. */
        var deleted: Boolean = false,
    )

    val events = mutableListOf<Event>()
    val calls = mutableListOf<String>()

    /** Ids whose text was read, in order. */
    val textReads = mutableListOf<Long>()
    var calendars = mutableListOf(synthetic(1), synthetic(2))
    var present = true
    var failWith: CalendarPortException.Kind? = null
    var failInsert = false
    var insertReturnsNull = false
    var failReminder = false

    /** A delete of a row with a sync id only sets `deleted` (as the real provider does); the test purges or undeletes it. */
    var softDeleteSynced = false
    private var next = 100L

    /** Runs after a `findOwn` has read its rows and before it returns them: a person's edit in the calendar app between check and delete. */
    var afterFind: (() -> Unit)? = null

    /** Runs after every provider call that changed an event; a test uses it to inject a concurrent change. */
    var afterInsert: (() -> Unit)? = null

    private fun enter(name: String) {
        calls += name
        failWith?.let { throw CalendarPortException(it) }
    }

    fun count(name: String) = calls.count { it == name }

    fun eventOf(uid: String): Event? = events.firstOrNull { it.uid == uid && !it.deleted }

    /** The sync adapter takes the delete: the soft-deleted row is gone for good. */
    fun purge(event: Event) {
        events.remove(event)
    }

    /** The sync adapter puts the row back (`deleted = 0`), as the owner phone did. */
    fun undelete(event: Event) {
        event.deleted = false
    }

    private fun live() = events.filter { !it.deleted }

    /** Deletes the rows [matching] as the provider would: a synced row is only flagged when [softDeleteSynced] is set. */
    private fun removeRows(matching: (Event) -> Boolean): Int {
        val hit = live().filter(matching)
        hit.forEach { if (softDeleteSynced && it.syncId != null) it.deleted = true else events.remove(it) }
        return hit.size
    }

    override fun available(): Boolean {
        enter("available")
        return present
    }

    override fun ownedCalendars(): List<CalendarInfo> {
        enter("ownedCalendars")
        return calendars.toList()
    }

    override fun insert(calendarId: Long, fields: EventFields, eventUid: String): Long? {
        enter("insert")
        if (failInsert) throw CalendarPortException(CalendarPortException.Kind.REFUSED)
        if (insertReturnsNull) return null
        val event = Event(
            next++, calendarId, eventUid, null, fields.startMs, fields.endMs, fields.allDay, fields.timezone,
            fields.title, fields.location, fields.description,
        )
        events += event
        afterInsert?.invoke()
        return event.id
    }

    override fun readOwn(eventId: Long, eventUid: String): EventRow? {
        enter("readOwn")
        return live().firstOrNull { it.id == eventId && it.uid == eventUid }?.let { row(it, read = true) }
    }

    override fun findOwn(eventUid: String, wantText: (EventMeta) -> Boolean): List<EventRow> {
        enter("findOwn")
        return live().filter { it.uid == eventUid }.map { row(it, wantText(meta(it))) }.also { afterFind?.invoke() }
    }

    override fun findBySyncId(syncId: String, calendarId: Long, wantText: (EventMeta) -> Boolean): List<EventRow> {
        enter("findBySyncId")
        return live().filter { it.syncId == syncId && it.calendarId == calendarId }.map { row(it, wantText(meta(it))) }
    }

    override fun probeOwn(eventId: Long, eventUid: String, wantText: (EventMeta) -> Boolean): EventRow? {
        enter("probeOwn")
        return events.firstOrNull { it.id == eventId && it.uid == eventUid }?.let { probeRow(it, wantText) }
    }

    override fun probeBySyncId(syncId: String, calendarId: Long, wantText: (EventMeta) -> Boolean): List<EventRow> {
        enter("probeBySyncId")
        return events.filter { it.syncId == syncId && it.calendarId == calendarId }.map { probeRow(it, wantText) }
    }

    override fun probeByUid(eventUid: String, wantText: (EventMeta) -> Boolean): List<EventRow> {
        enter("probeByUid")
        return events.filter { it.uid == eventUid }.map { probeRow(it, wantText) }
    }

    private fun probeRow(e: Event, wantText: (EventMeta) -> Boolean): EventRow = row(e, !e.deleted && wantText(meta(e)))

    override fun calendarFingerprint(calendarId: Long): String? {
        enter("calendarFingerprint")
        return calendars.firstOrNull { it.id == calendarId }?.fingerprint
    }

    override fun updateOwn(eventId: Long, eventUid: String, fields: EventFields): Int {
        enter("updateOwn")
        return live().filter { it.id == eventId && it.uid == eventUid }.onEach { apply(it, fields) }.size
    }

    override fun updateBySyncId(syncId: String, calendarId: Long, fields: EventFields): Int {
        enter("updateBySyncId")
        return live().filter { it.syncId == syncId && it.calendarId == calendarId }.onEach { apply(it, fields) }.size
    }

    override fun deleteOwn(eventId: Long, eventUid: String): Int {
        enter("deleteOwn")
        return removeRows { it.id == eventId && it.uid == eventUid }
    }

    override fun deleteExact(meta: EventMeta): Int {
        enter("deleteExact")
        return removeRows { it.id == meta.eventId && it.uid == meta.eventUid && meta(it) == meta }
    }

    override fun deleteBySyncId(syncId: String, calendarId: Long): Int {
        enter("deleteBySyncId")
        return removeRows { it.syncId == syncId && it.calendarId == calendarId }
    }

    override fun setReminder(eventId: Long, minutes: Int?) {
        enter("setReminder")
        if (failReminder) throw CalendarPortException(CalendarPortException.Kind.REFUSED)
        events.firstOrNull { it.id == eventId }?.reminder = minutes
    }

    private fun apply(event: Event, fields: EventFields) {
        event.title = fields.title
        event.location = fields.location
        event.description = fields.description
        event.start = fields.startMs
        event.end = fields.endMs
        event.allDay = fields.allDay
        event.zone = fields.timezone
    }

    private fun meta(e: Event) = EventMeta(e.id, e.calendarId, e.uid, e.syncId, e.start, e.end, e.allDay, e.zone, e.deleted)

    private fun row(e: Event, read: Boolean): EventRow {
        if (read) textReads += e.id
        return EventRow(meta(e), if (read) EventHash.of(e.title, e.location, e.description) else null)
    }

    /** Another app copies [source]'s whole row, hidden id included, and returns the copy. */
    fun copyOf(source: Event, edit: (Event) -> Unit = {}): Event = source.copy(id = next++).also {
        edit(it)
        events += it
    }

    companion object {
        /** A calendar the account owns. */
        fun synthetic(id: Long) = CalendarInfo(id, "LOCAL", "synthetic$id", "synthetic$id", "name$id", "Synthetic $id")
    }
}
