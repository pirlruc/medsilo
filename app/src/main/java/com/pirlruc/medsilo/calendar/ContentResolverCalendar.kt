package com.pirlruc.medsilo.calendar

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.database.Cursor
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Reminders
import com.pirlruc.medsilo.domain.appointment.EventHash
import com.pirlruc.medsilo.domain.appointment.EventMeta
import com.pirlruc.medsilo.domain.appointment.EventRow

/**
 * The calendar provider through [ContentResolver]; the only file that talks to `CalendarContract` for events.
 *
 * Every event query selects by `uid2445` or `_sync_id`, so a row of another app is never returned. There are two fixed
 * projections ([META] then [TEXT]) and a query never mixes them; the text columns are read only for a row whose metadata
 * already matched, hashed at once, and never kept or logged. `CUSTOM_APP_PACKAGE` and `CUSTOM_APP_URI` are never set.
 * A `SecurityException` becomes [CalendarPortException.Kind.NO_PERMISSION] and an `IllegalArgumentException`
 * [CalendarPortException.Kind.REFUSED]; any other `RuntimeException` becomes [CalendarPortException.Kind.FAILED].
 */
internal class ContentResolverCalendar(private val resolver: ContentResolver) : CalendarPort {
    override fun available(): Boolean = guarded {
        resolver.acquireContentProviderClient(CalendarContract.AUTHORITY)?.use { true } ?: false
    }

    override fun ownedCalendars(): List<CalendarInfo> = guarded {
        val rows = mutableListOf<CalendarInfo>()
        query(
            Calendars.CONTENT_URI,
            CALENDAR_PROJECTION,
            "${Calendars.CALENDAR_ACCESS_LEVEL} = ? AND ${Calendars.VISIBLE} = 1",
            arrayOf(OWNER),
        ) {
            rows += CalendarInfo(
                id = it.getLong(COL_ID),
                accountType = it.getString(COL_ACCOUNT_TYPE).orEmpty(),
                accountName = it.getString(COL_ACCOUNT_NAME).orEmpty(),
                ownerAccount = it.getString(COL_OWNER).orEmpty(),
                name = it.getString(COL_NAME).orEmpty(),
                displayName = it.getString(COL_DISPLAY).orEmpty(),
            )
        }
        rows
    }

    override fun insert(calendarId: Long, fields: EventFields, eventUid: String): Long? = guarded {
        val values = valuesOf(fields).apply {
            put(Events.CALENDAR_ID, calendarId)
            put(Events.UID_2445, eventUid)
        }
        resolver.insert(Events.CONTENT_URI, values)?.let { ContentUris.parseId(it) }
    }

    override fun readOwn(eventId: Long, eventUid: String): EventRow? = guarded {
        val selection = "${Events._ID} = ? AND ${Events.UID_2445} = ? AND ${Events.DELETED} = 0"
        val args = arrayOf(eventId.toString(), eventUid)
        metaRows(selection, args).firstOrNull()?.let { EventRow(it, textHash(selection, args)) }
    }

    override fun findOwn(eventUid: String, wantText: (EventMeta) -> Boolean): List<EventRow> =
        found("${Events.UID_2445} = ? AND ${Events.DELETED} = 0", arrayOf(eventUid), wantText)

    override fun findBySyncId(syncId: String, calendarId: Long, wantText: (EventMeta) -> Boolean): List<EventRow> =
        found(SYNC_SELECTION, arrayOf(syncId, calendarId.toString()), wantText)

    override fun probeOwn(eventId: Long, eventUid: String, wantText: (EventMeta) -> Boolean): EventRow? =
        found("${Events._ID} = ? AND ${Events.UID_2445} = ?", arrayOf(eventId.toString(), eventUid), liveText(wantText)).firstOrNull()

    override fun probeBySyncId(syncId: String, calendarId: Long, wantText: (EventMeta) -> Boolean): List<EventRow> =
        found("${Events._SYNC_ID} = ? AND ${Events.CALENDAR_ID} = ?", arrayOf(syncId, calendarId.toString()), liveText(wantText))

    override fun probeByUid(eventUid: String, wantText: (EventMeta) -> Boolean): List<EventRow> =
        found("${Events.UID_2445} = ?", arrayOf(eventUid), liveText(wantText))

    /** The text of a soft-deleted row is never read: it is on its way out. */
    private fun liveText(wantText: (EventMeta) -> Boolean): (EventMeta) -> Boolean = { !it.deleted && wantText(it) }

    override fun calendarFingerprint(calendarId: Long): String? = guarded {
        var print: String? = null
        query(Calendars.CONTENT_URI, FINGERPRINT_PROJECTION, "${Calendars._ID} = ?", arrayOf(calendarId.toString())) {
            print = CalendarInfo(
                id = calendarId,
                accountType = it.getString(0).orEmpty(),
                accountName = it.getString(1).orEmpty(),
                ownerAccount = it.getString(2).orEmpty(),
                name = it.getString(3).orEmpty(),
                displayName = "",
            ).fingerprint
        }
        print
    }

    override fun updateOwn(eventId: Long, eventUid: String, fields: EventFields): Int = guarded {
        resolver.update(
            Events.CONTENT_URI,
            valuesOf(fields),
            "${Events._ID} = ? AND ${Events.UID_2445} = ?",
            arrayOf(eventId.toString(), eventUid),
        )
    }

    override fun updateBySyncId(syncId: String, calendarId: Long, fields: EventFields): Int = guarded {
        resolver.update(Events.CONTENT_URI, valuesOf(fields), SYNC_SELECTION, arrayOf(syncId, calendarId.toString()))
    }

    override fun deleteOwn(eventId: Long, eventUid: String): Int = guarded {
        resolver.delete(Events.CONTENT_URI, "${Events._ID} = ? AND ${Events.UID_2445} = ?", arrayOf(eventId.toString(), eventUid))
    }

    override fun deleteExact(meta: EventMeta): Int = guarded {
        val uid = checkNotNull(meta.eventUid)
        val zone = meta.timezone
        val zoneTest = if (zone == null) "${Events.EVENT_TIMEZONE} IS NULL" else "${Events.EVENT_TIMEZONE} = ?"
        val selection = "${Events._ID} = ? AND ${Events.UID_2445} = ? AND ${Events.CALENDAR_ID} = ? AND ${Events.DTSTART} = ? AND " +
            "${Events.DTEND} = ? AND ${Events.ALL_DAY} = ? AND $zoneTest"
        val args = listOfNotNull(
            meta.eventId.toString(),
            uid,
            meta.calendarId.toString(),
            meta.startMs.toString(),
            meta.endMs.toString(),
            if (meta.allDay) "1" else "0",
            zone,
        )
        resolver.delete(Events.CONTENT_URI, selection, args.toTypedArray())
    }

    override fun deleteBySyncId(syncId: String, calendarId: Long): Int = guarded {
        resolver.delete(Events.CONTENT_URI, SYNC_SELECTION, arrayOf(syncId, calendarId.toString()))
    }

    override fun setReminder(eventId: Long, minutes: Int?) {
        guarded {
            resolver.delete(Reminders.CONTENT_URI, "${Reminders.EVENT_ID} = ?", arrayOf(eventId.toString()))
            if (minutes != null) {
                val row = ContentValues().apply {
                    put(Reminders.EVENT_ID, eventId)
                    put(Reminders.MINUTES, minutes)
                    put(Reminders.METHOD, Reminders.METHOD_ALERT)
                }
                resolver.insert(Reminders.CONTENT_URI, row)
            }
        }
    }

    private fun found(selection: String, args: Array<String>, wantText: (EventMeta) -> Boolean): List<EventRow> = guarded {
        metaRows(selection, args).map { meta ->
            val textArgs = args + meta.eventId.toString()
            EventRow(meta, if (wantText(meta)) textHash("$selection AND ${Events._ID} = ?", textArgs) else null)
        }
    }

    /** The metadata of every row that satisfies [selection]. No text column is read. */
    private fun metaRows(selection: String, args: Array<String>): List<EventMeta> {
        val rows = mutableListOf<EventMeta>()
        query(Events.CONTENT_URI, META, selection, args) {
            rows += EventMeta(
                eventId = it.getLong(M_ID),
                calendarId = it.getLong(M_CALENDAR),
                eventUid = it.getString(M_UID),
                syncId = it.getString(M_SYNC),
                startMs = it.getLong(M_START),
                endMs = it.getLong(M_END),
                allDay = it.getInt(M_ALL_DAY) != 0,
                timezone = it.getString(M_ZONE),
                deleted = it.getInt(M_DELETED) != 0,
            )
        }
        return rows
    }

    /** The hash of the text of the one row [selection] picks out, or null when no row does. The text itself is dropped here. */
    private fun textHash(selection: String, args: Array<String>): String? {
        var hash: String? = null
        query(Events.CONTENT_URI, TEXT, selection, args) {
            hash = EventHash.of(it.getString(T_TITLE), it.getString(T_LOCATION), it.getString(T_DESCRIPTION))
        }
        return hash
    }

    private fun query(uri: android.net.Uri, projection: Array<String>, selection: String, args: Array<String>, each: (Cursor) -> Unit) {
        resolver.query(uri, projection, selection, args, null)?.use { cursor ->
            while (cursor.moveToNext()) each(cursor)
        }
    }

    /** The values of an insert or update. Location and description are written as null when not shared, so a later update clears them. */
    private fun valuesOf(fields: EventFields): ContentValues = ContentValues().apply {
        put(Events.TITLE, fields.title)
        put(Events.EVENT_LOCATION, fields.location)
        put(Events.DESCRIPTION, fields.description)
        put(Events.DTSTART, fields.startMs)
        put(Events.DTEND, fields.endMs)
        put(Events.EVENT_TIMEZONE, fields.timezone)
        put(Events.ALL_DAY, if (fields.allDay) 1 else 0)
        put(Events.ACCESS_LEVEL, Events.ACCESS_PRIVATE)
        put(Events.AVAILABILITY, Events.AVAILABILITY_BUSY)
        put(Events.HAS_ALARM, if (fields.reminderMinutes != null) 1 else 0)
    }

    private inline fun <T> guarded(block: () -> T): T = try {
        block()
    } catch (_: SecurityException) {
        throw CalendarPortException(CalendarPortException.Kind.NO_PERMISSION)
    } catch (_: IllegalArgumentException) {
        throw CalendarPortException(CalendarPortException.Kind.REFUSED)
    } catch (_: RuntimeException) {
        // A database error or any other provider failure. Only the kind is kept: its message could carry event text.
        throw CalendarPortException(CalendarPortException.Kind.FAILED)
    }

    /** The two allow-listed event projections and the calendar ones. Tests assert that no query uses anything else. */
    companion object {
        /** Metadata only: ids, the hidden id, the sync id, deletion and the times. */
        val META: Array<String> = arrayOf(
            Events._ID,
            Events.CALENDAR_ID,
            Events.UID_2445,
            Events._SYNC_ID,
            Events.DELETED,
            Events.DTSTART,
            Events.DTEND,
            Events.ALL_DAY,
            Events.EVENT_TIMEZONE,
        )

        /** Text, read last and only for a row whose metadata matched. */
        val TEXT: Array<String> = arrayOf(Events._ID, Events.TITLE, Events.EVENT_LOCATION, Events.DESCRIPTION)

        /** What the calendar list needs. */
        val CALENDAR_PROJECTION: Array<String> = arrayOf(
            Calendars._ID,
            Calendars.ACCOUNT_TYPE,
            Calendars.ACCOUNT_NAME,
            Calendars.OWNER_ACCOUNT,
            Calendars.NAME,
            Calendars.CALENDAR_DISPLAY_NAME,
        )

        /** The four parts of a calendar's fingerprint. */
        val FINGERPRINT_PROJECTION: Array<String> = arrayOf(
            Calendars.ACCOUNT_TYPE,
            Calendars.ACCOUNT_NAME,
            Calendars.OWNER_ACCOUNT,
            Calendars.NAME,
        )

        private const val M_ID = 0
        private const val M_CALENDAR = 1
        private const val M_UID = 2
        private const val M_SYNC = 3
        private const val M_DELETED = 4
        private const val M_START = 5
        private const val M_END = 6
        private const val M_ALL_DAY = 7
        private const val M_ZONE = 8
        private const val T_TITLE = 1
        private const val T_LOCATION = 2
        private const val T_DESCRIPTION = 3
        private const val COL_ID = 0
        private const val COL_ACCOUNT_TYPE = 1
        private const val COL_ACCOUNT_NAME = 2
        private const val COL_OWNER = 3
        private const val COL_NAME = 4
        private const val COL_DISPLAY = 5
        private val OWNER = Calendars.CAL_ACCESS_OWNER.toString()
        private val SYNC_SELECTION = "${Events._SYNC_ID} = ? AND ${Events.CALENDAR_ID} = ? AND ${Events.DELETED} = 0"
    }
}
