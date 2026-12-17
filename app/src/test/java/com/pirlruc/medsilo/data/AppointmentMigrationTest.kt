package com.pirlruc.medsilo.data

import android.app.Application
import android.database.DatabaseUtils
import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.pirlruc.medsilo.data.local.MedsiloDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The v5 to v6 step: five new tables, nothing existing rebuilt, 12 FTS triggers, rollback on failure. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class AppointmentMigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        MedsiloDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory(),
    )

    private val context: Application = ApplicationProvider.getApplicationContext()

    private val syncTriggers = listOf("record_fts", "attachment_fts", "appointment_fts").flatMap { table ->
        listOf("BEFORE_UPDATE", "BEFORE_DELETE", "AFTER_UPDATE", "AFTER_INSERT").map { "room_fts_content_sync_${table}_$it" }
    }.sorted()

    private val tablesWithRowids = listOf("record", "attachment", "lab_result", "reading", "person_profile", "medication", "dose_schedule")

    private val newTables = listOf("appointment", "appointment_event", "appointment_record", "calendar_setting")

    private fun SupportSQLiteDatabase.strings(sql: String): List<String> = query(sql).use { cursor ->
        buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
    }

    private fun SupportSQLiteDatabase.count(sql: String): Int = query(sql).use {
        it.moveToFirst()
        it.getInt(0)
    }

    private fun seedVersionFive(name: String) {
        helper.createDatabase(name, 5).apply {
            execSQL("INSERT INTO person_profile (id, display_name, birth_year, created_at) VALUES ('default', 'Me', 1980, 5)")
            execSQL("INSERT INTO record (id, type, title, date_epoch_day, provider, notes, created_at, updated_at) VALUES ('r0', 'other', 'Gone', 1, NULL, NULL, 1, 1)")
            execSQL("INSERT INTO record (id, type, title, date_epoch_day, provider, notes, created_at, updated_at) VALUES ('r1', 'lab_panel', 'Hemograma anual', 20000, 'Lab A', 'n1', 1, 2)")
            execSQL("INSERT INTO record (id, type, title, date_epoch_day, created_at, updated_at) VALUES ('r2', 'other', 'Segundo registo', 20001, 3, 4)")
            execSQL("INSERT INTO attachment VALUES ('a1', 'r1', 'image/png', 'one.png', 10, X'0102', 1, 6, 0, NULL)")
            execSQL("INSERT INTO reading VALUES ('g0', 'GLUCOSE', 1000, 0, '5.0', NULL, 'mmol/L', NULL, 'MANUAL', 'manual:g0', NULL, 1)")
            execSQL("INSERT INTO reading VALUES ('g1', 'GLUCOSE', 2000, 0, '5.5', NULL, 'mmol/L', NULL, 'MANUAL', 'manual:g1', NULL, 2)")
            execSQL("INSERT INTO medication (id, label, kind, stock_unit, refill_lead_days, archived, created_at) VALUES ('m0', 'Gone', 'SCHEDULED', 'u', 7, 0, 1)")
            execSQL("INSERT INTO medication (id, label, kind, stock_unit, refill_lead_days, archived, created_at) VALUES ('m1', 'Synthetic tablet', 'SCHEDULED', 'u', 7, 0, 2)")
            // Deleted first rows leave gaps in the rowids, which a table rebuild would close.
            execSQL("DELETE FROM record WHERE id = 'r0'")
            execSQL("DELETE FROM reading WHERE id = 'g0'")
            execSQL("DELETE FROM medication WHERE id = 'm0'")
            close()
        }
    }

    private fun rowids(db: SupportSQLiteDatabase): Map<String, List<String>> = tablesWithRowids.associateWith { db.strings("SELECT rowid || '|' || id FROM $it ORDER BY rowid") }

    private fun appointment(id: String, reason: String, uid: String = "uid-$id") = "INSERT INTO appointment VALUES ('$id', '$uid', 20100, 600, 30, 'Europe/Lisbon', 1, 2, '$reason', 'Dra. Mónica', NULL, NULL, 'PLANNED', 0, NULL, NULL, 1, 1, 1)"

    @Test
    fun versionFiveDataSurvivesAndGainsTheAppointmentTables() {
        seedVersionFive("v5-data")
        val before = helper.runMigrationsAndValidate("v5-data", 5, true).use(::rowids)
        val db = helper.runMigrationsAndValidate("v5-data", 6, true)
        assertEquals(listOf("Me|1980|5"), db.strings("SELECT display_name || '|' || birth_year || '|' || created_at FROM person_profile"))
        assertEquals(listOf("r1|Hemograma anual", "r2|Segundo registo"), db.strings("SELECT id || '|' || title FROM record ORDER BY id"))
        assertEquals(listOf("g1|5.5"), db.strings("SELECT id || '|' || value_text FROM reading"))
        assertEquals(listOf("m1|Synthetic tablet|1"), db.strings("SELECT id || '|' || label || '|' || reminders_enabled FROM medication"))
        newTables.forEach { assertEquals(0, db.count("SELECT COUNT(*) FROM $it")) }
        // A table rebuild would renumber rowids: every existing table must keep the very same rows.
        assertEquals(before, rowids(db))
        assertEquals(
            listOf("index_lab_result_attachment_id", "index_lab_result_record_id_sort_order"),
            db.strings("SELECT name FROM pragma_index_list('lab_result') WHERE origin = 'c' ORDER BY name"),
        )
        assertEquals(
            listOf("index_appointment_ics_uid|1", "index_appointment_starts_at_ms|0"),
            db.strings("SELECT name || '|' || \"unique\" FROM pragma_index_list('appointment') WHERE origin = 'c' ORDER BY name"),
        )
        assertEquals(
            listOf("notices|INTEGER|1|0", "written_timezone|TEXT|0|null"),
            db.strings(
                "SELECT name || '|' || type || '|' || \"notnull\" || '|' || COALESCE(dflt_value, 'null') FROM pragma_table_info('appointment_event') " +
                    "WHERE name IN ('notices', 'written_timezone') ORDER BY name",
            ),
        )
        assertEquals(
            listOf("direct_enabled|1|0"),
            db.strings("SELECT name || '|' || \"notnull\" || '|' || dflt_value FROM pragma_table_info('calendar_setting') WHERE name = 'direct_enabled'"),
        )
    }

    @Test
    fun roomOpeningAVersionFiveFileHasAllTwelveSyncTriggersAndSearchesWithAndWithoutAccents() {
        seedVersionFive("v5-opened")
        val database = Room.databaseBuilder(context, MedsiloDatabase::class.java, "v5-opened").allowMainThreadQueries().build()
        try {
            val raw = database.openHelper.writableDatabase
            assertEquals(12, syncTriggers.size)
            assertEquals(syncTriggers, raw.strings("SELECT name FROM sqlite_master WHERE type = 'trigger' AND name LIKE 'room_fts_content_sync_%' ORDER BY name"))
            assertEquals(6, raw.version)
            raw.execSQL(appointment("p1", "Consulta de Cardiologia"))
            listOf("monica", "Mónica", "MÓNICA", "cardiologia", "card").forEach {
                assertEquals(it, 1, raw.count("SELECT COUNT(*) FROM appointment_fts WHERE appointment_fts MATCH '\"$it*\"'"))
            }
            raw.execSQL("UPDATE appointment SET provider = 'Dr. João' WHERE id = 'p1'")
            assertEquals(1, raw.count("SELECT COUNT(*) FROM appointment_fts WHERE appointment_fts MATCH '\"joao*\"'"))
            assertEquals(0, raw.count("SELECT COUNT(*) FROM appointment_fts WHERE appointment_fts MATCH '\"monica*\"'"))
            raw.execSQL("INSERT INTO appointment_fts(appointment_fts) VALUES('integrity-check')")
            raw.execSQL("INSERT INTO record_fts(record_fts) VALUES('integrity-check')")
            raw.execSQL("INSERT INTO attachment_fts(attachment_fts) VALUES('integrity-check')")
            assertEquals(1, raw.count("SELECT COUNT(*) FROM record_fts WHERE record_fts MATCH '\"hemograma*\"'"))
        } finally {
            database.close()
        }
    }

    @Test
    fun foreignKeysCascadeAsDesignedOnTheMigratedFile() {
        seedVersionFive("v5-keys")
        val database = Room.databaseBuilder(context, MedsiloDatabase::class.java, "v5-keys").allowMainThreadQueries().build()
        try {
            val raw = database.openHelper.writableDatabase
            assertThrows(SQLiteConstraintException::class.java) {
                raw.execSQL("INSERT INTO appointment_event VALUES ('nobody', 'LINKED', NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, 0, 1, 0)")
            }
            raw.execSQL(appointment("p1", "One"))
            raw.execSQL(appointment("p2", "Two"))
            raw.execSQL("INSERT INTO appointment_record VALUES ('p1', 'r1')")
            assertThrows(SQLiteConstraintException::class.java) { raw.execSQL("INSERT INTO appointment_record VALUES ('p2', 'r1')") }
            assertThrows(SQLiteConstraintException::class.java) { raw.execSQL(appointment("p3", "Three", uid = "uid-p1")) }
            raw.execSQL("DELETE FROM record WHERE id = 'r1'")
            assertEquals(0, raw.count("SELECT COUNT(*) FROM appointment_record"))
            assertEquals(2, raw.count("SELECT COUNT(*) FROM appointment"))
            raw.execSQL("INSERT INTO appointment_record VALUES ('p1', 'r2')")
            raw.execSQL("DELETE FROM appointment WHERE id = 'p1'")
            assertEquals(0, raw.count("SELECT COUNT(*) FROM appointment_record"))
            assertEquals(1, raw.count("SELECT COUNT(*) FROM record WHERE id = 'r2'"))
        } finally {
            database.close()
        }
    }

    private fun failedMigrationRollsBack(name: String, squatter: String, failure: Class<out Exception>) {
        seedVersionFive(name)
        val path = context.getDatabasePath(name)
        SQLiteDatabase.openDatabase(path.path, null, SQLiteDatabase.OPEN_READWRITE).use { it.execSQL(squatter) }
        val database = Room.databaseBuilder(context, MedsiloDatabase::class.java, name).allowMainThreadQueries().build()
        try {
            assertThrows(failure) { database.openHelper.writableDatabase }
        } finally {
            database.close()
        }
        SQLiteDatabase.openDatabase(path.path, null, SQLiteDatabase.OPEN_READONLY).use { raw ->
            assertEquals(5, raw.version)
            assertEquals(2L, DatabaseUtils.longForQuery(raw, "SELECT COUNT(*) FROM record", null))
            assertEquals(1L, DatabaseUtils.longForQuery(raw, "SELECT COUNT(*) FROM medication", null))
            assertEquals(0L, DatabaseUtils.longForQuery(raw, "SELECT COUNT(*) FROM sqlite_master WHERE name IN ('appointment', 'appointment_event', 'appointment_fts')", null))
            val triggers = DatabaseUtils.stringForQuery(raw, "SELECT group_concat(name) FROM (SELECT name FROM sqlite_master WHERE type = 'trigger' ORDER BY name)", null)
            assertEquals(syncTriggers.filterNot { it.contains("_appointment_fts_") }.joinToString(","), triggers)
        }
    }

    @Test
    fun aV6MigrationOverASquattingSettingTableFailsValidationAndRollsBack() {
        failedMigrationRollsBack("v5-squatter", "CREATE TABLE calendar_setting (x TEXT)", IllegalStateException::class.java)
    }

    @Test
    fun aV6MigrationThatFailsAStatementRollsBackAndKeepsVersionFive() {
        failedMigrationRollsBack("v5-broken", "CREATE TABLE appointment_record (x TEXT)", SQLiteException::class.java)
    }
}
