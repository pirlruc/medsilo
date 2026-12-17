package com.pirlruc.medsilo.calendar

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import com.pirlruc.medsilo.domain.appointment.LinkState
import com.pirlruc.medsilo.domain.appointment.WrittenValues
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The cleanup's two queries and their mapping, run on plain SQLite (SQLCipher cannot run on the JVM). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class LinkQueriesTest {
    private lateinit var db: SQLiteDatabase

    @Before
    fun open() {
        db = SQLiteDatabase.create(null)
    }

    @After
    fun close() = db.close()

    private fun tables() {
        db.execSQL("CREATE TABLE calendar_setting (id INTEGER PRIMARY KEY, direct_enabled INTEGER)")
        db.execSQL(
            "CREATE TABLE appointment_event (appointment_id TEXT, state TEXT, calendar_id INTEGER, calendar_fingerprint TEXT, " +
                "event_id INTEGER, event_uid TEXT, retired_event_uids TEXT, sync_id TEXT, written_start_ms INTEGER, " +
                "written_end_ms INTEGER, written_all_day INTEGER, written_timezone TEXT, written_text_hash TEXT)",
        )
    }

    private fun read() = LinkQueries.read { db.rawQuery(it, emptyArray()) }

    private fun linked(id: String, state: String) {
        db.execSQL(
            "INSERT INTO appointment_event VALUES (?, ?, 3, 'fp', 7, 'uid', 'a,b,', 'sync', 10, 20, 1, 'UTC', 'hash')",
            arrayOf(id, state),
        )
    }

    @Test
    fun aFileWithoutTheTablesGivesNothing() {
        val read = read()
        assertFalse(read.directEnabled)
        assertTrue(read.links.isEmpty())
    }

    @Test
    fun aLinkIsMappedWithEveryColumnTheDeletionRuleNeeds() {
        tables()
        db.execSQL("INSERT INTO calendar_setting VALUES (1, 1)")
        linked("a1", "LINKED")
        val read = read()
        assertTrue(read.directEnabled)
        val link = read.links.single()
        assertEquals("a1", link.appointmentId)
        assertEquals(LinkState.LINKED, link.state)
        assertEquals(listOf("uid", "a", "b"), link.allUids)
        assertEquals(3L, link.calendarId)
        assertEquals("fp", link.fingerprint)
        assertEquals(7L, link.eventId)
        assertEquals("sync", link.syncId)
        assertEquals(WrittenValues(3, 10, 20, true, "UTC", "hash"), link.written)
        assertNull(link.consentedTextHash)
    }

    @Test
    fun anUnknownStateIsDroppedAndMissingValuesGiveNoWrittenValues() {
        tables()
        linked("a1", "FUTURE_STATE")
        db.execSQL("INSERT INTO appointment_event VALUES ('a2', 'PENDING_INSERT', NULL, NULL, NULL, 'u2', NULL, NULL, NULL, NULL, NULL, NULL, NULL)")
        val links = read().links
        assertEquals(listOf("a2"), links.map { it.appointmentId })
        val link = links.single()
        assertNull(link.written)
        assertNull(link.calendarId)
        assertNull(link.eventId)
        assertEquals(emptyList<String>(), link.allUids.drop(1))
        assertFalse(read().directEnabled)
    }

    @Test
    fun anOffSettingReadsAsOff() {
        tables()
        db.execSQL("INSERT INTO calendar_setting VALUES (1, 0)")
        assertFalse(read().directEnabled)
    }

    @Test
    fun anyOtherSqlErrorIsNotHidden() {
        assertThrows(SQLiteException::class.java) { LinkQueries.read { throw SQLiteException("disk I/O error") } }
    }

    @Test
    fun leftoversAreReadAsLinksWithoutAnAppointment() {
        tables()
        db.execSQL(
            "CREATE TABLE calendar_leftover (event_uid TEXT, state TEXT, calendar_id INTEGER, calendar_fingerprint TEXT, event_id INTEGER, " +
                "retired_event_uids TEXT, sync_id TEXT, written_start_ms INTEGER, written_end_ms INTEGER, written_all_day INTEGER, " +
                "written_timezone TEXT, written_text_hash TEXT)",
        )
        db.execSQL("INSERT INTO calendar_leftover VALUES ('lu', 'STILL_IN_CALENDAR', 3, 'fp', 7, 'r1', 'sync', 10, 20, 0, 'UTC', 'hash')")
        db.execSQL("INSERT INTO calendar_leftover VALUES ('bad', 'FUTURE', 3, 'fp', 7, NULL, 'sync', 10, 20, 0, 'UTC', 'hash')")
        val link = read().links.single()
        assertEquals("", link.appointmentId)
        assertEquals(LinkState.STILL_IN_CALENDAR, link.state)
        assertTrue(link.state.managesEvent)
        assertEquals(listOf("lu", "r1"), link.allUids)
        assertEquals("sync", link.syncId)
        assertEquals(WrittenValues(3, 10, 20, false, "UTC", "hash"), link.written)
    }
}
