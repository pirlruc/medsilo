package com.pirlruc.medsilo.data

import android.app.Application
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.pirlruc.medsilo.data.local.MedsiloDatabase
import com.pirlruc.medsilo.data.local.RecordEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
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

    @Test
    fun roomOpeningAVersionOneFileMigratesItAndKeepsTheSearchIndexInStep() {
        helper.createDatabase("opened-by-room", 1).close()
        val context = ApplicationProvider.getApplicationContext<Application>()
        val database = Room.databaseBuilder(context, MedsiloDatabase::class.java, "opened-by-room").allowMainThreadQueries().build()
        try {
            runBlocking {
                database.recordDao().upsert(RecordEntity("r1", "other", "Cardiology visit", 1, null, null, 1, 1, null, null, null, null, null, null))
                val hits = database.recordDao().observeMatching("\"cardi*\"", 0, emptyList(), null, null, 0, emptyList()).first()
                assertEquals(listOf("r1"), hits.map { it.record.id })
            }
        } finally {
            database.close()
        }
    }
}
