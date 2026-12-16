package com.pirlruc.medsilo.calendar

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri

/**
 * A stand-in for `com.android.calendar` backed by in-memory SQLite, so a selection is really evaluated: a query that
 * forgets `uid2445 = ?` returns another app's row here too. It records every call and can refuse like a revoked grant.
 */
internal class FakeCalendarProvider : ContentProvider() {
    /** One query as the provider saw it. */
    data class Query(val table: String, val projection: List<String>, val selection: String?, val args: List<String>)

    val queries = mutableListOf<Query>()
    val inserts = mutableListOf<Pair<String, ContentValues>>()
    val updates = mutableListOf<Triple<String, ContentValues, String?>>()
    val deletes = mutableListOf<Pair<String, String?>>()
    var denied = false
    var refuse = false

    /** When set, every call throws it, as a provider whose database failed would. */
    var failWith: RuntimeException? = null
    private lateinit var db: SQLiteDatabase

    override fun onCreate(): Boolean {
        db = object : SQLiteOpenHelper(context, null, null, 1) {
            override fun onCreate(db: SQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE Events (_id INTEGER PRIMARY KEY AUTOINCREMENT, calendar_id INTEGER, uid2445 TEXT, _sync_id TEXT, " +
                        "deleted INTEGER DEFAULT 0, dtstart INTEGER, dtend INTEGER, allDay INTEGER, eventTimezone TEXT, title TEXT, " +
                        "eventLocation TEXT, description TEXT, accessLevel INTEGER, availability INTEGER, hasAlarm INTEGER, " +
                        "customAppPackage TEXT, customAppUri TEXT)",
                )
                db.execSQL(
                    "CREATE TABLE Calendars (_id INTEGER PRIMARY KEY, account_type TEXT, account_name TEXT, ownerAccount TEXT, name TEXT, " +
                        "calendar_displayName TEXT, calendar_access_level INTEGER, visible INTEGER)",
                )
                db.execSQL("CREATE TABLE Reminders (_id INTEGER PRIMARY KEY AUTOINCREMENT, event_id INTEGER, minutes INTEGER, method INTEGER)")
            }

            override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }.writableDatabase
        return true
    }

    private fun check() {
        failWith?.let { throw it }
        if (denied) throw SecurityException("no grant")
        if (refuse) throw IllegalArgumentException("refused")
    }

    private fun table(uri: Uri): String = uri.lastPathSegment.orEmpty().replaceFirstChar { it.uppercase() }

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, sortOrder: String?): Cursor {
        check()
        queries += Query(table(uri), projection?.toList().orEmpty(), selection, args?.toList().orEmpty())
        return db.query(table(uri), projection, selection, args, null, null, sortOrder)
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri {
        check()
        inserts += table(uri) to ContentValues(values)
        val id = db.insertOrThrow(table(uri), null, values)
        return Uri.withAppendedPath(uri, id.toString())
    }

    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?): Int {
        check()
        updates += Triple(table(uri), ContentValues(values), selection)
        return db.update(table(uri), values, selection, args)
    }

    override fun delete(uri: Uri, selection: String?, args: Array<String>?): Int {
        check()
        deletes += table(uri) to selection
        return db.delete(table(uri), selection, args)
    }

    override fun getType(uri: Uri): String? = null

    /** Adds a calendar row. */
    fun calendar(id: Long, type: String = "LOCAL", account: String = "synthetic", owner: String = account, name: String = "name", access: Int = 700, visible: Int = 1) {
        db.execSQL(
            "INSERT INTO Calendars VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
            arrayOf<Any>(id, type, account, owner, name, "Display $name", access, visible),
        )
    }

    /** Adds an event row directly, as another app or a sync would. */
    fun event(
        id: Long,
        calendar: Long = 1,
        uid: String? = null,
        sync: String? = null,
        deleted: Int = 0,
        start: Long = 1_000,
        end: Long = 2_000,
        allDay: Int = 0,
        zone: String? = "UTC",
        title: String? = "t",
        location: String? = null,
        description: String? = null,
    ) {
        db.execSQL(
            "INSERT INTO Events (_id, calendar_id, uid2445, _sync_id, deleted, dtstart, dtend, allDay, eventTimezone, title, eventLocation, description) " +
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            arrayOf<Any?>(id, calendar, uid, sync, deleted, start, end, allDay, zone, title, location, description),
        )
    }

    /** The ids of the events still there. */
    fun eventIds(): List<Long> = db.rawQuery("SELECT _id FROM Events ORDER BY _id", null).use { c -> generateSequence { if (c.moveToNext()) c.getLong(0) else null }.toList() }

    /** One column of one event. */
    fun column(id: Long, name: String): String? = db.rawQuery("SELECT $name FROM Events WHERE _id = ?", arrayOf(id.toString())).use { if (it.moveToFirst()) it.getString(0) else null }

    /** The minutes of the reminders of [eventId]. */
    fun reminders(eventId: Long): List<Int> = db.rawQuery("SELECT minutes FROM Reminders WHERE event_id = ?", arrayOf(eventId.toString())).use { c ->
        generateSequence { if (c.moveToNext()) c.getInt(0) else null }.toList()
    }

    /** A reminder row, as the provider would already hold one. */
    fun reminder(eventId: Long, minutes: Int) {
        db.execSQL("INSERT INTO Reminders (event_id, minutes, method) VALUES (?, ?, 1)", arrayOf<Any>(eventId, minutes))
    }
}
