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
import com.pirlruc.medsilo.data.local.MedsiloDatabase_Impl
import java.io.File
import java.net.JarURLConnection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The v4 to v5 step: additive, no rebuild of an existing table, FTS triggers intact, rollback on failure. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class MedicationMigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        MedsiloDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory(),
    )

    private val context: Application = ApplicationProvider.getApplicationContext()

    private val syncTriggers = listOf("record_fts", "attachment_fts").flatMap { table ->
        listOf("BEFORE_UPDATE", "BEFORE_DELETE", "AFTER_UPDATE", "AFTER_INSERT").map { "room_fts_content_sync_${table}_$it" }
    }.sorted()

    /** After a real Room open of any older file: v6 also creates the appointment index's triggers. */
    private val openedTriggers = (syncTriggers + listOf("BEFORE_UPDATE", "BEFORE_DELETE", "AFTER_UPDATE", "AFTER_INSERT").map { "room_fts_content_sync_appointment_fts_$it" }).sorted()

    private val tablesWithRowids = listOf("record", "attachment", "lab_result", "reading", "person_profile")

    private fun SupportSQLiteDatabase.strings(sql: String): List<String> = query(sql).use { cursor ->
        buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
    }

    private fun SupportSQLiteDatabase.count(sql: String): Int = query(sql).use {
        it.moveToFirst()
        it.getInt(0)
    }

    private fun seedVersionFour(name: String) {
        helper.createDatabase(name, 4).apply {
            execSQL("INSERT INTO person_profile (id, display_name, birth_year, created_at) VALUES ('default', 'Me', 1980, 5)")
            execSQL("INSERT INTO record (id, type, title, date_epoch_day, provider, notes, created_at, updated_at) VALUES ('r0', 'other', 'Gone', 1, NULL, NULL, 1, 1)")
            execSQL("INSERT INTO record (id, type, title, date_epoch_day, provider, notes, created_at, updated_at) VALUES ('r1', 'lab_panel', 'Hemograma anual', 20000, 'Lab A', 'n1', 1, 2)")
            execSQL("INSERT INTO record (id, type, title, date_epoch_day, created_at, updated_at) VALUES ('r2', 'other', 'Segundo registo', 20001, 3, 4)")
            execSQL("INSERT INTO attachment VALUES ('a1', 'r1', 'image/png', 'one.png', 10, X'0102', 1, 6, 0, NULL)")
            execSQL("INSERT INTO attachment VALUES ('a2', 'r1', 'application/pdf', 'two.pdf', 20, X'0304', 1, 7, 1, 'Hemoglobina 13,5 g/dL')")
            execSQL("INSERT INTO lab_result VALUES ('l1', 'r1', 'a2', 0, 'hemoglobin', 'Hemoglobina', '', '13.5', 'g/dL', '12', '16', 0, 0)")
            execSQL("INSERT INTO reading VALUES ('g0', 'GLUCOSE', 1000, 0, '5.0', NULL, 'mmol/L', NULL, 'MANUAL', 'manual:g0', NULL, 1)")
            execSQL("INSERT INTO reading VALUES ('g1', 'GLUCOSE', 2000, 0, '5.5', NULL, 'mmol/L', NULL, 'MANUAL', 'manual:g1', NULL, 2)")
            // Deleted first rows leave gaps in the rowids, which a table rebuild would close.
            execSQL("DELETE FROM record WHERE id = 'r0'")
            execSQL("DELETE FROM reading WHERE id = 'g0'")
            close()
        }
    }

    private fun rowids(db: SupportSQLiteDatabase): Map<String, List<String>> = tablesWithRowids.associateWith { db.strings("SELECT rowid || '|' || id FROM $it ORDER BY rowid") }

    @Test
    fun versionFourDataSurvivesAndGainsTheMedicationTables() {
        seedVersionFour("v4-data")
        val before = helper.runMigrationsAndValidate("v4-data", 4, true).use(::rowids)
        val db = helper.runMigrationsAndValidate("v4-data", 5, true)
        assertEquals(listOf("Me|1980|5"), db.strings("SELECT display_name || '|' || birth_year || '|' || created_at FROM person_profile"))
        assertEquals(listOf("r1|Hemograma anual|Lab A", "r2|Segundo registo|null"), db.strings("SELECT id || '|' || title || '|' || COALESCE(provider, 'null') FROM record ORDER BY id"))
        assertEquals(listOf("a1|0102", "a2|0304"), db.strings("SELECT id || '|' || lower(hex(sha256)) FROM attachment ORDER BY id"))
        assertEquals(listOf("l1|r1|a2|13.5"), db.strings("SELECT id || '|' || record_id || '|' || attachment_id || '|' || value_text FROM lab_result"))
        assertEquals(listOf("g1|5.5"), db.strings("SELECT id || '|' || value_text FROM reading"))
        listOf("medication", "dose_schedule", "dose_log", "stock_event").forEach { assertEquals(0, db.count("SELECT COUNT(*) FROM $it")) }
        // The reminder switch is a column of the new table, created with it: on (1) unless a row says otherwise.
        assertEquals(
            listOf("reminders_enabled|INTEGER|1|1"),
            db.strings("SELECT name || '|' || type || '|' || \"notnull\" || '|' || dflt_value FROM pragma_table_info('medication') WHERE name = 'reminders_enabled'"),
        )
        db.execSQL("INSERT INTO medication (id, label, kind, stock_unit, refill_lead_days, archived, created_at) VALUES ('m1', 'Test', 'SCHEDULED', 'u', 7, 0, 1)")
        assertEquals(1, db.count("SELECT reminders_enabled FROM medication WHERE id = 'm1'"))
        db.execSQL("DELETE FROM medication")
        assertEquals(
            listOf("index_dose_log_medication_id_schedule_id_sched_epoch_day_sched_minute|1", "index_dose_log_schedule_id|0"),
            db.strings("SELECT name || '|' || \"unique\" FROM pragma_index_list('dose_log') WHERE origin = 'c' ORDER BY name"),
        )
        assertEquals(
            listOf("dose_schedule|NO ACTION"),
            db.strings("SELECT \"table\" || '|' || on_delete FROM pragma_foreign_key_list('dose_log') WHERE \"table\" = 'dose_schedule'"),
        )
        // A table rebuild would renumber rowids: every existing table must keep the very same rows.
        assertEquals(before, rowids(db))
        assertEquals(
            listOf("index_lab_result_attachment_id", "index_lab_result_record_id_sort_order"),
            db.strings("SELECT name FROM pragma_index_list('lab_result') WHERE origin = 'c' ORDER BY name"),
        )
        db.execSQL("INSERT INTO attachment_fts(attachment_fts) VALUES('integrity-check')")
    }

    @Test
    fun roomOpeningAVersionFourFileKeepsAllEightSyncTriggers() {
        seedVersionFour("v4-opened")
        val database = Room.databaseBuilder(context, MedsiloDatabase::class.java, "v4-opened").allowMainThreadQueries().build()
        try {
            val raw = database.openHelper.writableDatabase
            assertEquals(12, openedTriggers.size)
            assertEquals(openedTriggers, raw.strings("SELECT name FROM sqlite_master WHERE type = 'trigger' AND name LIKE 'room_fts_content_sync_%' ORDER BY name"))
            assertEquals(6, raw.version)
            assertEquals(1, raw.count("SELECT COUNT(*) FROM record_fts WHERE record_fts MATCH '\"hemograma*\"'"))
            raw.execSQL("UPDATE record SET title = 'Perfil lipidico' WHERE id = 'r1'")
            assertEquals(1, raw.count("SELECT COUNT(*) FROM record_fts WHERE record_fts MATCH '\"lipidico*\"'"))
            assertEquals(0, raw.count("SELECT COUNT(*) FROM record_fts WHERE record_fts MATCH '\"hemograma*\"'"))
            raw.execSQL("INSERT INTO record_fts(record_fts) VALUES('integrity-check')")
            raw.execSQL("INSERT INTO attachment_fts(attachment_fts) VALUES('integrity-check')")
        } finally {
            database.close()
        }
    }

    @Test
    fun aRoomOpenedDatabaseEnforcesForeignKeysAndRejectsAnOrphanDoseLog() {
        // T0 measured PRAGMA foreign_keys = 1 and a rejected orphan on a device through SupportOpenHelperFactory: the
        // KSP-generated open delegate runs the pragma in onOpen. Robolectric's SQLite also defaults to on, so this
        // alone is not proof of the production value; the next test pins the generated pragma itself.
        val database = Room.databaseBuilder(context, MedsiloDatabase::class.java, "fk-on").allowMainThreadQueries().build()
        try {
            val raw = database.openHelper.writableDatabase
            assertEquals(1, raw.count("PRAGMA foreign_keys"))
            assertThrows(SQLiteConstraintException::class.java) {
                raw.execSQL("INSERT INTO dose_log VALUES ('d1', 'no-such-medicine', NULL, 1, 1, 1, 'UTC', 'TAKEN', 1, 'APP', NULL)")
            }
            assertEquals(0, raw.count("SELECT COUNT(*) FROM dose_log"))
        } finally {
            database.close()
        }
    }

    @Test
    fun theGeneratedOpenDelegateEnablesForeignKeys() {
        // Room's KSP output is the only place the pragma is set (sqlcipher-android defaults it off), so the compiled
        // MedsiloDatabase_Impl classes must carry the statement. A Room upgrade that drops it fails here.
        val url = requireNotNull(MedsiloDatabase_Impl::class.java.getResource("MedsiloDatabase_Impl.class"))
        val classes: List<ByteArray> = if (url.protocol == "jar") {
            val jar = (url.openConnection() as JarURLConnection).jarFile
            jar.entries().asSequence().filter { it.name.contains("MedsiloDatabase_Impl") }.map { jar.getInputStream(it).readBytes() }.toList()
        } else {
            requireNotNull(File(url.toURI()).parentFile).listFiles { file -> file.name.startsWith("MedsiloDatabase_Impl") }.orEmpty().map { it.readBytes() }
        }
        assertTrue(classes.isNotEmpty())
        val marker = "PRAGMA foreign_keys = ON".toByteArray(Charsets.UTF_8)
        assertTrue(classes.any { bytes -> (0..bytes.size - marker.size).any { i -> marker.indices.all { bytes[i + it] == marker[it] } } })
    }

    private fun failedMigrationRollsBack(name: String, squatter: String, failure: Class<out Exception>) {
        seedVersionFour(name)
        val path = context.getDatabasePath(name)
        SQLiteDatabase.openDatabase(path.path, null, SQLiteDatabase.OPEN_READWRITE).use { it.execSQL(squatter) }
        val database = Room.databaseBuilder(context, MedsiloDatabase::class.java, name).allowMainThreadQueries().build()
        try {
            assertThrows(failure) { database.openHelper.writableDatabase }
        } finally {
            database.close()
        }
        SQLiteDatabase.openDatabase(path.path, null, SQLiteDatabase.OPEN_READONLY).use { raw ->
            assertEquals(4, raw.version)
            assertEquals(2L, DatabaseUtils.longForQuery(raw, "SELECT COUNT(*) FROM record", null))
            assertEquals(1L, DatabaseUtils.longForQuery(raw, "SELECT COUNT(*) FROM lab_result", null))
            assertEquals(1L, DatabaseUtils.longForQuery(raw, "SELECT COUNT(*) FROM reading", null))
            assertEquals(0L, DatabaseUtils.longForQuery(raw, "SELECT COUNT(*) FROM sqlite_master WHERE name IN ('dose_log', 'stock_event')", null))
            val triggers = DatabaseUtils.stringForQuery(raw, "SELECT group_concat(name) FROM (SELECT name FROM sqlite_master WHERE type = 'trigger' ORDER BY name)", null)
            assertEquals(syncTriggers.joinToString(","), triggers)
        }
    }

    @Test
    fun aV5MigrationOverASquattingMedicationTableFailsValidationAndRollsBack() {
        failedMigrationRollsBack("v4-squatter", "CREATE TABLE medication (x TEXT)", IllegalStateException::class.java)
    }

    @Test
    fun aV5MigrationThatFailsAStatementRollsBackAndKeepsVersionFour() {
        failedMigrationRollsBack("v4-broken", "CREATE TABLE dose_schedule (x TEXT)", SQLiteException::class.java)
    }

    @Test
    fun aV5MigrationThatFailsValidationRollsBackAndKeepsVersionFour() {
        val nullableKey = "CREATE TABLE medication (id TEXT, label TEXT NOT NULL, kind TEXT NOT NULL, stock_unit TEXT NOT NULL, " +
            "refill_lead_days INTEGER NOT NULL, archived INTEGER NOT NULL, created_at INTEGER NOT NULL, " +
            "reminders_enabled INTEGER NOT NULL DEFAULT 1, PRIMARY KEY(id))"
        failedMigrationRollsBack("v4-invalid", nullableKey, IllegalStateException::class.java)
    }

    @Test
    fun theDatabaseStaysAtVersionSixWithNoSeventhSchema() {
        val directory = File("schemas/com.pirlruc.medsilo.data.local.MedsiloDatabase")
        assertTrue(File(directory, "6.json").isFile)
        assertTrue(!File(directory, "7.json").exists())
        assertEquals(6, directory.listFiles()!!.maxOf { it.nameWithoutExtension.toInt() })
    }
}
