package com.pirlruc.medsilo

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.test.core.app.ApplicationProvider
import com.pirlruc.medsilo.data.local.MedsiloDatabase
import com.pirlruc.medsilo.domain.person.PersonRegistry
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class AppContainerTest {
    private lateinit var application: Application
    private lateinit var prefs: SharedPreferences
    private val opened = mutableListOf<Pair<String, ByteArray>>()
    private val databases = mutableListOf<MedsiloDatabase>()
    private var failOpen = false
    private var onDisk = false
    private val recovery = "ABCD-1234-EFGH-5678"

    private val directory: File get() = checkNotNull(application.getDatabasePath(PersonRegistry.DEFAULT_FILE).parentFile)

    @Before
    fun setUp() {
        application = ApplicationProvider.getApplicationContext()
        prefs = application.getSharedPreferences("container-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        directory.mkdirs()
        File(directory, PersonRegistry.REGISTRY_FILE).delete()
    }

    @After
    fun tearDown() {
        databases.forEach { runCatching { it.close() } }
    }

    private fun container(): AppContainer = AppContainer(application, prefs, { fileName, passphrase ->
        opened += fileName to passphrase
        if (failOpen) error("not a database")
        val builder = if (onDisk) {
            Room.databaseBuilder(application, MedsiloDatabase::class.java, fileName)
        } else {
            Room.inMemoryDatabaseBuilder(application, MedsiloDatabase::class.java)
        }
        builder.allowMainThreadQueries().build().also { databases += it }
    })

    private fun unlocked(): AppContainer = container().also { assertTrue(it.keyring.provision("1234", recovery)) }

    @Test
    fun startsLockedOnTheOwnerAndRefusesProfilesUntilOpen() {
        val container = container()
        assertFalse(container.isDatabaseOpen())
        assertEquals("medsilo.db", container.databaseFileName())
        assertEquals(listOf("default"), container.people().map { it.id })
        assertTrue(runCatching { container.profiles }.exceptionOrNull() is IllegalStateException)
    }

    @Test
    fun openUsesThePersonKeyAndCloseZeroesItAfterwards() = runBlocking {
        val container = unlocked()
        container.openDatabase()
        container.openDatabase()
        assertEquals(1, opened.size)
        val (file, key) = opened.single()
        assertEquals("medsilo.db", file)
        assertEquals(32, key.size)
        assertTrue(container.isDatabaseOpen())
        assertEquals("Me", container.profiles.ensure("default", "ignored").displayName)
        container.closeDatabase()
        assertFalse(container.isDatabaseOpen())
        assertTrue(key.all { it == 0.toByte() })
        container.closeDatabase()
    }

    @Test
    fun openFailureClosesAndZeroesTheKeyAndRethrows() {
        val container = unlocked()
        failOpen = true
        assertTrue(runCatching { container.openDatabase() }.exceptionOrNull() is IllegalStateException)
        assertFalse(container.isDatabaseOpen())
        assertTrue(opened.single().second.all { it == 0.toByte() })
    }

    @Test
    fun openWhileLockedFails() {
        val error = runCatching { container().openDatabase() }.exceptionOrNull()
        assertEquals("Database key is unavailable.", error?.message)
    }

    @Test
    fun unreadableDatabaseClosesTheHandleAndRethrows() {
        val container = AppContainer(application, prefs, { _, _ ->
            Room.inMemoryDatabaseBuilder(application, MedsiloDatabase::class.java)
                .openHelperFactory(WrongKeyFactory)
                .build()
        })
        container.keyring.provision("1234", recovery)
        val error = runCatching { container.openDatabase() }.exceptionOrNull()
        assertEquals("file is not a database", error?.message)
        assertFalse(container.isDatabaseOpen())
    }

    @Test
    fun createPersonNeedsAnOpenKeyringAndRollsBackWhenTheRegistryCannotBeWritten() {
        val locked = container()
        assertNull(locked.createPerson("Anna"))
        val container = unlocked()
        assertEquals("anna", container.createPerson("Anna")?.id)
        assertTrue(container.isAvailable("anna"))
        assertNull(container.createPerson("Anna"))
        assertNull(container.createPerson("  "))
        File(directory, PersonRegistry.REGISTRY_FILE).delete()
        File(directory, PersonRegistry.REGISTRY_FILE).mkdir()
        assertNull(container.createPerson("Bob"))
        assertFalse(container.keyring.hasPerson("bob"))
        File(directory, PersonRegistry.REGISTRY_FILE).deleteRecursively()
    }

    @Test
    fun switchingPeopleStaysUnlockedAndUsesSeparateKeysAndFiles() {
        val container = unlocked()
        container.openDatabase()
        container.createPerson("Anna")
        assertFalse(container.switchPerson("ghost"))
        assertTrue(container.switchPerson("default"))
        assertTrue(container.switchPerson("anna"))
        assertEquals("medsilo-anna.db", container.databaseFileName())
        assertTrue(container.keyring.isOpen())
        assertTrue(container.isDatabaseOpen())
        assertEquals(listOf("medsilo.db", "medsilo-anna.db"), opened.map { it.first })
        assertEquals("anna", runBlocking { container.profiles.ensure("anna", "x") }.id)
    }

    @Test
    fun switchWhileLockedOnlyRecordsTheSelection() {
        val container = unlocked()
        container.createPerson("Anna")
        container.keyring.close()
        assertTrue(container.switchPerson("anna"))
        assertFalse(container.isDatabaseOpen())
        assertEquals("anna", container.personSelection.id)
    }

    @Test
    fun theActivePersonSurvivesAProcessRestart() {
        val first = unlocked()
        first.createPerson("Anna")
        first.switchPerson("anna")
        assertEquals("anna", container().personSelection.id)
        prefs.edit().putString("active_person", "ghost").commit()
        assertEquals("default", container().personSelection.id)
        prefs.edit().putString("active_person", " ").commit()
        assertEquals("default", container().personSelection.id)
    }

    @Test
    fun deleteRemovesTheKeyTheDatabaseFilesAndTheRowAndLeavesTheOwnerOpen() {
        onDisk = true
        val container = unlocked()
        container.createPerson("Anna")
        container.switchPerson("anna")
        val files = listOf("medsilo-anna.db", "medsilo-anna.db-wal", "medsilo-anna.db-shm", "medsilo-anna.db-journal")
        files.forEach { File(directory, it).apply { if (!exists()) writeText("x") } }
        assertTrue(container.deletePerson("anna"))
        assertFalse(container.keyring.hasPerson("anna"))
        files.forEach { assertFalse(it, File(directory, it).exists()) }
        assertEquals(listOf("default"), container.people().map { it.id })
        assertEquals("default", container.personSelection.id)
        assertTrue(container.isDatabaseOpen())
        assertTrue(container.keyring.isOpen())
    }

    @Test
    fun deleteRefusesTheOwnerAndUnknownIdsAndSurvivesAMissingKey() {
        val container = unlocked()
        container.createPerson("Anna")
        assertFalse(container.deletePerson("default"))
        assertFalse(container.deletePerson("ghost"))
        container.keyring.removePerson("anna")
        assertFalse(container.isAvailable("anna"))
        assertFalse(container.switchPerson("anna"))
        assertTrue(container.deletePerson("anna"))
        assertEquals(listOf("default"), container.people().map { it.id })
    }

    @Test
    fun deleteFailsWhenTheOwnerCannotBeReopened() {
        val container = unlocked()
        container.createPerson("Anna")
        container.switchPerson("anna")
        prefs.edit().clear().commit()
        assertFalse(container.deletePerson("anna"))
    }

    @Test
    fun peopleSourceDelegatesToTheContainer() {
        val container = unlocked()
        val source = com.pirlruc.medsilo.ui.home.ContainerPeople(container)
        assertEquals("default", source.activeId())
        assertEquals("anna", source.create("Anna")?.id)
        assertEquals(listOf("default", "anna"), source.people().map { it.id })
        assertTrue(source.available("anna"))
        assertTrue(source.switchTo("anna"))
        assertEquals("anna", source.activeId())
        assertTrue(source.delete("anna"))
        assertEquals(listOf("default"), source.people().map { it.id })
    }
}

private object WrongKeyFactory : SupportSQLiteOpenHelper.Factory {
    override fun create(configuration: SupportSQLiteOpenHelper.Configuration): SupportSQLiteOpenHelper = object : SupportSQLiteOpenHelper {
        override val databaseName: String? = configuration.name
        override val writableDatabase: SupportSQLiteDatabase get() = error("file is not a database")
        override val readableDatabase: SupportSQLiteDatabase get() = error("file is not a database")

        override fun setWriteAheadLoggingEnabled(enabled: Boolean) = Unit

        override fun close() = Unit
    }
}
