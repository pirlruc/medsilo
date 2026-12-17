package com.pirlruc.medsilo.calendar

import android.database.Cursor
import android.database.sqlite.SQLiteException
import com.pirlruc.medsilo.domain.appointment.CalendarLink
import com.pirlruc.medsilo.domain.appointment.LinkState
import com.pirlruc.medsilo.domain.appointment.WrittenValues
import java.io.File
import net.zetetic.database.sqlcipher.SQLiteDatabase

/** What the cleanup needs from a person's file: whether calendar updates were on, and the links (only the columns it reads). */
internal data class PersonLinks(val directEnabled: Boolean, val links: List<CalendarLink>)

/**
 * Reads one person's calendar links straight from the named database file, without Room. It never creates, migrates or
 * writes, and it closes the file before it returns, so the caller can zero the key before any provider call.
 */
internal fun interface PersonDatabaseReader {
    /** The links in [file], read with [key]; null when the file cannot be opened or read. A missing table means no rows. */
    fun readLinks(file: File, key: ByteArray): PersonLinks?
}

/**
 * The production reader: a read-only SQLCipher open (`OPEN_READONLY`, never `CREATE_IF_NECESSARY`, no hook) of the file
 * that exists. It is a few lines because the JVM cannot run SQLCipher; [LinkQueries] holds the SQL and the mapping and
 * is tested on plain SQLite. A device proves the open itself (checks D10a-h).
 */
internal object SqlCipherPersonDatabaseReader : PersonDatabaseReader {
    override fun readLinks(file: File, key: ByteArray): PersonLinks? {
        val database = try {
            SQLiteDatabase.openDatabase(file.path, key, null, SQLiteDatabase.OPEN_READONLY, null, null)
        } catch (_: SQLiteException) {
            return null
        }
        return try {
            LinkQueries.read { sql -> database.rawQuery(sql, emptyArray<String>()) }
        } catch (_: SQLiteException) {
            null
        } finally {
            database.close()
        }
    }
}

/** The two queries of the cleanup and how their rows become links. Plain SQL, so a test can run it on any SQLite. */
internal object LinkQueries {
    /** Whether this person had calendar updates on. */
    const val SETTING_SQL: String = "SELECT direct_enabled FROM calendar_setting WHERE id = 1"

    /** Every column the one deletion rule needs: the link, the fingerprint of its calendar and the written values. */
    const val LINKS_SQL: String =
        "SELECT appointment_id, state, calendar_id, calendar_fingerprint, event_id, event_uid, retired_event_uids, sync_id, " +
            "written_start_ms, written_end_ms, written_all_day, written_timezone, written_text_hash FROM appointment_event"

    /** The leftovers (events of deleted appointments whose removal was not confirmed), in the same column order as [LINKS_SQL]'s link fields. */
    const val LEFTOVERS_SQL: String =
        "SELECT event_uid, state, calendar_id, calendar_fingerprint, event_id, event_uid, retired_event_uids, sync_id, " +
            "written_start_ms, written_end_ms, written_all_day, written_timezone, written_text_hash FROM calendar_leftover"

    private const val NO_TABLE = "no such table"
    private const val C_ID = 0
    private const val C_STATE = 1
    private const val C_CALENDAR = 2
    private const val C_PRINT = 3
    private const val C_EVENT = 4
    private const val C_UID = 5
    private const val C_RETIRED = 6
    private const val C_SYNC = 7
    private const val C_START = 8
    private const val C_END = 9
    private const val C_ALL_DAY = 10
    private const val C_ZONE = 11
    private const val C_TEXT = 12

    /** Runs both queries through [query]. A file that predates the tables (never opened by this version) gives no rows. */
    fun read(query: (String) -> Cursor): PersonLinks {
        val enabled = rowsOrNone(query, SETTING_SQL) { cursor -> cursor.getInt(0) != 0 }.firstOrNull() ?: false
        val links = rowsOrNone(query, LINKS_SQL, ::linkOf).filterNotNull()
        val leftovers = rowsOrNone(query, LEFTOVERS_SQL, ::leftoverOf).filterNotNull()
        return PersonLinks(enabled, links + leftovers)
    }

    private fun <T> rowsOrNone(query: (String) -> Cursor, sql: String, map: (Cursor) -> T): List<T> = try {
        query(sql).use { cursor ->
            val rows = mutableListOf<T>()
            while (cursor.moveToNext()) rows += map(cursor)
            rows
        }
    } catch (error: SQLiteException) {
        if (error.message.orEmpty().contains(NO_TABLE)) emptyList() else throw error
    }

    /** A leftover as a link with no appointment (its id column holds the hidden id, but the link's id is empty). */
    private fun leftoverOf(cursor: Cursor): CalendarLink? = linkOf(cursor)?.copy(appointmentId = "")

    private fun linkOf(cursor: Cursor): CalendarLink? {
        val state = LinkState.fromCode(cursor.getString(C_STATE)) ?: return null
        val calendar = cursor.longOrNull(C_CALENDAR)
        val start = cursor.longOrNull(C_START)
        val end = cursor.longOrNull(C_END)
        val allDay = if (cursor.isNull(C_ALL_DAY)) null else cursor.getInt(C_ALL_DAY) != 0
        val zone = cursor.getString(C_ZONE)
        val text = cursor.getString(C_TEXT)
        val written = if (calendar == null || start == null || end == null || allDay == null || zone == null || text == null) {
            null
        } else {
            WrittenValues(calendar, start, end, allDay, zone, text)
        }
        return CalendarLink(
            appointmentId = cursor.getString(C_ID),
            state = state,
            eventUid = cursor.getString(C_UID),
            retiredUids = cursor.getString(C_RETIRED).orEmpty().split(",").filter { it.isNotEmpty() },
            calendarId = calendar,
            fingerprint = cursor.getString(C_PRINT),
            eventId = cursor.longOrNull(C_EVENT),
            syncId = cursor.getString(C_SYNC),
            writtenRevision = null,
            written = written,
            consentedTextHash = null,
            notices = 0,
            changedAt = 0,
        )
    }

    private fun Cursor.longOrNull(index: Int): Long? = if (isNull(index)) null else getLong(index)
}
