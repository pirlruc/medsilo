package com.pirlruc.medsilo.data

import android.app.Application
import android.database.DatabaseUtils
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.pirlruc.medsilo.data.local.AttachmentEntity
import com.pirlruc.medsilo.data.local.MedsiloDatabase
import com.pirlruc.medsilo.data.local.ReadingEntity
import com.pirlruc.medsilo.data.local.RecordEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class RecordMigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        MedsiloDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory(),
    )

    @Test
    fun versionOneKeepsItsProfileAndGainsTheRecordTablesAndSearchIndex() {
        helper.createDatabase("migration-test", 1).apply {
            execSQL("INSERT INTO person_profile (id, display_name, birth_year, created_at) VALUES ('default', 'Me', 1980, 5)")
            close()
        }
        val db = helper.runMigrationsAndValidate("migration-test", 2, true)
        db.query("SELECT display_name, birth_year FROM person_profile").use {
            assertEquals(true, it.moveToFirst())
            assertEquals("Me", it.getString(0))
            assertEquals(1980, it.getInt(1))
        }
        listOf("record", "attachment", "tag", "record_tag", "record_fts").forEach { table ->
            db.query("SELECT COUNT(*) FROM $table").use { assertEquals(true, it.moveToFirst()) }
        }
    }

    private val syncTriggers = listOf("record_fts", "attachment_fts").flatMap { table ->
        listOf("BEFORE_UPDATE", "BEFORE_DELETE", "AFTER_UPDATE", "AFTER_INSERT").map { "room_fts_content_sync_${table}_$it" }
    }.sorted()

    /** After a real Room open of any older file: v6 also creates the appointment index's triggers. */
    private val openedTriggers = (syncTriggers + listOf("BEFORE_UPDATE", "BEFORE_DELETE", "AFTER_UPDATE", "AFTER_INSERT").map { "room_fts_content_sync_appointment_fts_$it" }).sorted()

    private fun SupportSQLiteDatabase.strings(sql: String): List<String> = query(sql).use { cursor ->
        buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
    }

    private fun SupportSQLiteDatabase.count(sql: String): Int = query(sql).use {
        it.moveToFirst()
        it.getInt(0)
    }

    private fun SupportSQLiteDatabase.seedRows() {
        execSQL("INSERT INTO person_profile (id, display_name, birth_year, created_at) VALUES ('default', 'Me', 1980, 5)")
        execSQL("INSERT INTO record (id, type, title, date_epoch_day, provider, notes, created_at, updated_at) VALUES ('r1', 'lab_panel', 'Hemograma anual', 20000, 'Lab A', 'n1', 1, 2)")
        execSQL("INSERT INTO record (id, type, title, date_epoch_day, created_at, updated_at) VALUES ('r2', 'other', 'Segundo registo', 20001, 3, 4)")
        execSQL("INSERT INTO attachment VALUES ('a1', 'r1', 'image/png', 'one.png', 10, X'0102', 1, 6, 0, NULL)")
        execSQL("INSERT INTO attachment VALUES ('a2', 'r1', 'application/pdf', 'two.pdf', 20, X'0304', 1, 7, 1, 'Hemoglobina 13,5 g/dL')")
        execSQL("INSERT INTO attachment VALUES ('a3', 'r2', 'image/png', NULL, 30, X'0506', 1, 8, 0, NULL)")
        execSQL("INSERT INTO tag (id, name, normalized_name) VALUES (1, 'Heart', 'heart')")
        execSQL("INSERT INTO record_tag (record_id, tag_id) VALUES ('r1', 1)")
    }

    private fun seedVersionTwo(name: String) {
        helper.createDatabase(name, 2).apply {
            seedRows()
            close()
        }
    }

    private fun seedVersionThree(name: String) {
        helper.createDatabase(name, 3).apply {
            seedRows()
            // A deleted first row leaves a gap in the rowids, which a table rebuild would close.
            execSQL("INSERT INTO lab_result VALUES ('l0', 'r2', NULL, 9, NULL, 'Gone', '', '1', 'mg/L', NULL, NULL, 0, 0)")
            execSQL("INSERT INTO lab_result VALUES ('l1', 'r1', 'a2', 0, 'hemoglobin', 'Hemoglobina', '', '13.5', 'g/dL', '12', '16', 0, 0)")
            execSQL("INSERT INTO lab_result VALUES ('l2', 'r1', NULL, 1, NULL, 'Outro', '<', '5', 'mg/L', NULL, NULL, 0, 0)")
            execSQL("INSERT INTO lab_result VALUES ('l3', 'r2', NULL, 0, 'glucose', 'Glicose', '', '92', 'mg/dL', '70', '99', 0, 0)")
            execSQL("DELETE FROM lab_result WHERE id = 'l0'")
            close()
        }
    }

    @Test
    fun versionTwoDataSurvivesAndGainsLabTables() {
        seedVersionTwo("v2-data")
        val db = helper.runMigrationsAndValidate("v2-data", 3, true)
        assertEquals(listOf("Me|1980|5"), db.strings("SELECT display_name || '|' || birth_year || '|' || created_at FROM person_profile"))
        assertEquals(
            listOf("r1|lab_panel|Hemograma anual|20000|Lab A|n1|1|2", "r2|other|Segundo registo|20001|null|null|3|4"),
            db.strings("SELECT id || '|' || type || '|' || title || '|' || date_epoch_day || '|' || COALESCE(provider, 'null') || '|' || COALESCE(notes, 'null') || '|' || created_at || '|' || updated_at FROM record ORDER BY id"),
        )
        assertEquals(
            listOf("a1|r1|image/png|one.png|10|1|6|0|null", "a2|r1|application/pdf|two.pdf|20|1|7|1|Hemoglobina 13,5 g/dL", "a3|r2|image/png|null|30|1|8|0|null"),
            db.strings("SELECT id || '|' || record_id || '|' || media_type || '|' || COALESCE(display_name, 'null') || '|' || plain_size || '|' || format_version || '|' || created_at || '|' || sort_order || '|' || COALESCE(extracted_text, 'null') FROM attachment ORDER BY id"),
        )
        assertEquals(listOf("hex:0102", "hex:0304", "hex:0506"), db.strings("SELECT 'hex:' || lower(hex(sha256)) FROM attachment ORDER BY id"))
        assertEquals(listOf("r1|Heart"), db.strings("SELECT rt.record_id || '|' || t.name FROM record_tag rt JOIN tag t ON t.id = rt.tag_id"))
        assertEquals(0, db.count("SELECT COUNT(*) FROM lab_result"))
        assertEquals(
            listOf("attachment|SET NULL", "record|CASCADE"),
            db.strings("SELECT \"table\" || '|' || on_delete FROM pragma_foreign_key_list('lab_result')").sorted(),
        )
    }

    @Test
    fun rebuildIndexesTextThatExistedBeforeTheMigration() {
        seedVersionTwo("v2-rebuild")
        val db = helper.runMigrationsAndValidate("v2-rebuild", 3, true)
        val expected = db.strings("SELECT rowid FROM attachment WHERE id = 'a2'")
        assertEquals(1, expected.size)
        assertEquals(expected, db.strings("SELECT docid FROM attachment_fts WHERE attachment_fts MATCH '\"hemoglobina*\"'"))
        assertEquals(emptyList<String>(), db.strings("SELECT docid FROM attachment_fts WHERE attachment_fts MATCH '\"creatinina*\"'"))
    }

    private fun matches(database: MedsiloDatabase, text: String): List<String> = runBlocking {
        database.recordDao().observeMatching("\"$text*\"", 0, emptyList(), null, null, 0, emptyList()).first().map { it.record.id }
    }

    private fun attachment(id: String, recordId: String, text: String?) = AttachmentEntity(id, recordId, "image/png", null, 5, byteArrayOf(9), 1, 1, 9, text)

    @Test
    fun roomOpeningAVersionTwoFileCreatesAllSyncTriggersAndTheyFire() {
        seedVersionTwo("v2-opened")
        val context = ApplicationProvider.getApplicationContext<Application>()
        val database = Room.databaseBuilder(context, MedsiloDatabase::class.java, "v2-opened").allowMainThreadQueries().build()
        try {
            val raw = database.openHelper.writableDatabase
            assertEquals(openedTriggers, raw.strings("SELECT name FROM sqlite_master WHERE type = 'trigger' AND name LIKE 'room_fts_content_sync_%' ORDER BY name"))
            assertEquals(listOf("r1"), matches(database, "hemoglobina"))
            assertEquals(listOf("r1"), matches(database, "hemograma"))
            runBlocking {
                val dao = database.attachmentDao()
                assertEquals(1, dao.setExtractedText("a3", "r2", "Creatinina elevada"))
                assertEquals(listOf("r2"), matches(database, "creatinina"))
                assertEquals(1, dao.setExtractedText("a3", "r2", null))
                assertEquals(emptyList<String>(), matches(database, "creatinina"))
                raw.execSQL("UPDATE attachment SET sort_order = 5 WHERE id = 'a2'")
                assertEquals(listOf("r1"), matches(database, "hemoglobina"))
                assertEquals(1, dao.setExtractedText("a3", "r2", "H\u00e9moglobine basse"))
                assertEquals(listOf("r2"), matches(database, "hemoglobine"))
                assertEquals(1, dao.delete("a2"))
                assertEquals(emptyList<String>(), matches(database, "hemoglobina"))
                dao.insert(attachment("a4", "r1", "Colesterol total"))
                assertEquals(listOf("r1"), matches(database, "colesterol"))
                assertEquals(0, dao.setExtractedText("a4", "r2", "wrong record"))
            }
            raw.execSQL("INSERT INTO attachment_fts(attachment_fts) VALUES('integrity-check')")
        } finally {
            database.close()
        }
    }

    @Test
    fun versionThreeDataSurvivesAndGainsReadingTables() {
        seedVersionThree("v3-data")
        val before = helper.runMigrationsAndValidate("v3-data", 3, true).use { it.strings("SELECT rowid || '|' || id FROM lab_result ORDER BY rowid") }
        assertEquals(listOf("2|l1", "3|l2", "4|l3"), before)
        val db = helper.runMigrationsAndValidate("v3-data", 4, true)
        assertEquals(listOf("Me|1980|5"), db.strings("SELECT display_name || '|' || birth_year || '|' || created_at FROM person_profile"))
        assertEquals(
            listOf("r1|Hemograma anual|20000|Lab A", "r2|Segundo registo|20001|null"),
            db.strings("SELECT id || '|' || title || '|' || date_epoch_day || '|' || COALESCE(provider, 'null') FROM record ORDER BY id"),
        )
        assertEquals(listOf("a1|0102", "a2|0304", "a3|0506"), db.strings("SELECT id || '|' || lower(hex(sha256)) FROM attachment ORDER BY id"))
        assertEquals(
            listOf("l1|r1|a2|hemoglobin|13.5|g/dL|12|16", "l2|r1|null|null|5|mg/L|null|null", "l3|r2|null|glucose|92|mg/dL|70|99"),
            db.strings(
                "SELECT id || '|' || record_id || '|' || COALESCE(attachment_id, 'null') || '|' || COALESCE(analyte_id, 'null') || '|' || value_text || '|' || unit || '|' || " +
                    "COALESCE(ref_low_text, 'null') || '|' || COALESCE(ref_high_text, 'null') FROM lab_result ORDER BY id",
            ),
        )
        assertEquals(listOf("a2|Hemoglobina 13,5 g/dL"), db.strings("SELECT id || '|' || extracted_text FROM attachment WHERE extracted_text IS NOT NULL"))
        assertEquals(0, db.count("SELECT COUNT(*) FROM reading"))
        assertEquals(0, db.count("SELECT COUNT(*) FROM glucose_setting"))
        assertEquals(
            listOf("index_reading_batch_id|0", "index_reading_kind_measured_at|0", "index_reading_kind_source_source_key|1"),
            db.strings("SELECT name || '|' || \"unique\" FROM pragma_index_list('reading') WHERE origin = 'c' ORDER BY name"),
        )
        assertEquals(
            listOf("index_lab_result_attachment_id", "index_lab_result_record_id_sort_order"),
            db.strings("SELECT name FROM pragma_index_list('lab_result') WHERE origin = 'c' ORDER BY name"),
        )
        // A table rebuild would renumber rowids: the rows of lab_result must be the very same rows.
        assertEquals(before, db.strings("SELECT rowid || '|' || id FROM lab_result ORDER BY rowid"))
        assertEquals(0, db.count("SELECT COUNT(*) FROM pragma_foreign_key_check"))
        db.execSQL("INSERT INTO attachment_fts(attachment_fts) VALUES('integrity-check')")
    }

    @Test
    fun roomOpeningAVersionThreeFileKeepsAllSyncTriggersAndTheyFire() {
        seedVersionThree("v3-opened")
        val context = ApplicationProvider.getApplicationContext<Application>()
        val database = Room.databaseBuilder(context, MedsiloDatabase::class.java, "v3-opened").allowMainThreadQueries().build()
        try {
            val raw = database.openHelper.writableDatabase
            assertEquals(openedTriggers, raw.strings("SELECT name FROM sqlite_master WHERE type = 'trigger' AND name LIKE 'room_fts_content_sync_%' ORDER BY name"))
            assertEquals(12, openedTriggers.size)
            assertEquals(listOf("r1"), matches(database, "hemograma"))
            runBlocking {
                database.recordDao().upsert(RecordEntity("r1", "lab_panel", "Perfil lipidico", 20000, "Lab A", "n1", 1, 3, null, null, null, null, null, null))
                assertEquals(listOf("r1"), matches(database, "lipidico"))
                assertEquals(emptyList<String>(), matches(database, "hemograma"))
                val dao = database.attachmentDao()
                assertEquals(1, dao.setExtractedText("a3", "r2", "Creatinina elevada"))
                assertEquals(listOf("r2"), matches(database, "creatinina"))
                database.readingDao().insert(ReadingEntity("g1", "GLUCOSE", 1_000, 0, "5.5", null, "mmol/L", null, "MANUAL", "manual:g1", null, 1))
                assertEquals(listOf("r1"), matches(database, "lipidico"))
                assertEquals(listOf("r2"), matches(database, "creatinina"))
                assertEquals(1, raw.count("SELECT COUNT(*) FROM reading"))
            }
            assertEquals(3, raw.count("SELECT COUNT(*) FROM lab_result"))
            raw.execSQL("INSERT INTO attachment_fts(attachment_fts) VALUES('integrity-check')")
        } finally {
            database.close()
        }
    }

    @Test
    fun roomOpeningAVersionOneFileMigratesThroughAllSteps() {
        helper.createDatabase("opened-by-room", 1).close()
        val context = ApplicationProvider.getApplicationContext<Application>()
        val database = Room.databaseBuilder(context, MedsiloDatabase::class.java, "opened-by-room").allowMainThreadQueries().build()
        try {
            assertEquals(openedTriggers, database.openHelper.writableDatabase.strings("SELECT name FROM sqlite_master WHERE type = 'trigger' AND name LIKE 'room_fts_content_sync_%' ORDER BY name"))
            runBlocking {
                database.recordDao().upsert(RecordEntity("r1", "other", "Cardiology visit", 1, null, null, 1, 1, null, null, null, null, null, null))
                database.attachmentDao().insert(attachment("a1", "r1", "Glicemia em jejum"))
                assertEquals(listOf("r1"), matches(database, "cardi"))
                assertEquals(listOf("r1"), matches(database, "glicemia"))
            }
            assertEquals(0, database.openHelper.writableDatabase.count("SELECT COUNT(*) FROM reading"))
        } finally {
            database.close()
        }
    }

    private fun failedMigrationRollsBack(name: String, fromVersion: Int, squatter: String, failure: Class<out Exception>) {
        if (fromVersion == 2) seedVersionTwo(name) else seedVersionThree(name)
        val context = ApplicationProvider.getApplicationContext<Application>()
        val path = context.getDatabasePath(name)
        SQLiteDatabase.openDatabase(path.path, null, SQLiteDatabase.OPEN_READWRITE).use { it.execSQL(squatter) }
        val database = Room.databaseBuilder(context, MedsiloDatabase::class.java, name).allowMainThreadQueries().build()
        try {
            assertThrows(failure) { database.openHelper.writableDatabase }
        } finally {
            database.close()
        }
        SQLiteDatabase.openDatabase(path.path, null, SQLiteDatabase.OPEN_READONLY).use { raw ->
            assertEquals(fromVersion, raw.version)
            assertEquals(2L, DatabaseUtils.longForQuery(raw, "SELECT COUNT(*) FROM record", null))
            val triggers = DatabaseUtils.stringForQuery(raw, "SELECT group_concat(name) FROM (SELECT name FROM sqlite_master WHERE type = 'trigger' ORDER BY name)", null)
            if (fromVersion == 2) {
                assertEquals(0L, DatabaseUtils.longForQuery(raw, "SELECT COUNT(*) FROM sqlite_master WHERE name = 'attachment_fts'", null))
                assertEquals(syncTriggers.filter { it.contains("_record_fts_") }.joinToString(","), triggers)
            } else {
                assertEquals(3L, DatabaseUtils.longForQuery(raw, "SELECT COUNT(*) FROM lab_result", null))
                assertEquals(0L, DatabaseUtils.longForQuery(raw, "SELECT COUNT(*) FROM sqlite_master WHERE name = 'glucose_setting'", null))
                assertEquals(syncTriggers.joinToString(","), triggers)
            }
        }
    }

    @Test
    fun aMigrationThatFailsValidationRollsBackAndKeepsVersionTwo() {
        val sameColumnsNoKeys = "CREATE TABLE lab_result (id TEXT NOT NULL, record_id TEXT NOT NULL, attachment_id TEXT, sort_order INTEGER NOT NULL, " +
            "analyte_id TEXT, raw_name TEXT NOT NULL, comparator TEXT NOT NULL, value_text TEXT NOT NULL, unit TEXT NOT NULL, ref_low_text TEXT, " +
            "ref_high_text TEXT, ref_low_open INTEGER NOT NULL, ref_high_open INTEGER NOT NULL, PRIMARY KEY(id))"
        failedMigrationRollsBack("v2-invalid", 2, sameColumnsNoKeys, IllegalStateException::class.java)
    }

    @Test
    fun aMigrationThatFailsAStatementRollsBackAndKeepsVersionTwo() {
        failedMigrationRollsBack("v2-broken", 2, "CREATE TABLE lab_result (x TEXT)", SQLiteException::class.java)
    }

    @Test
    fun aV4MigrationThatFailsAStatementRollsBackAndKeepsVersionThree() {
        failedMigrationRollsBack("v3-broken", 3, "CREATE TABLE reading (x TEXT)", SQLiteException::class.java)
    }

    @Test
    fun aV4MigrationThatFailsValidationRollsBackAndKeepsVersionThree() {
        val nullableKey = "CREATE TABLE reading (id TEXT NOT NULL, kind TEXT NOT NULL, measured_at INTEGER NOT NULL, zone_offset_sec INTEGER NOT NULL, " +
            "value_text TEXT NOT NULL, value2_text TEXT, unit TEXT NOT NULL, context TEXT, source TEXT NOT NULL, source_key TEXT, batch_id TEXT, " +
            "created_at INTEGER NOT NULL, PRIMARY KEY(id))"
        failedMigrationRollsBack("v3-invalid", 3, nullableKey, IllegalStateException::class.java)
    }
}
