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
    private val opened = mutableListOf<Pair<String, Int>>()
    private val databases = mutableListOf<MedsiloDatabase>()
    private var failOpen = false

    @Before
    fun setUp() {
        application = ApplicationProvider.getApplicationContext()
        prefs = application.getSharedPreferences("container-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        application.getDatabasePath(PersonRegistry.DEFAULT_FILE).parentFile?.mkdirs()
        java.io.File(application.getDatabasePath(PersonRegistry.DEFAULT_FILE).parentFile, PersonRegistry.REGISTRY_FILE).delete()
    }

    @After
    fun tearDown() {
        databases.forEach { runCatching { it.close() } }
    }

    private fun container(): AppContainer = AppContainer(application, prefs) { fileName, passphrase ->
        opened += fileName to passphrase.size
        if (failOpen) error("not a database")
        Room.inMemoryDatabaseBuilder(application, MedsiloDatabase::class.java).allowMainThreadQueries().build().also { databases += it }
    }

    @Test
    fun startsLockedOnTheOwnerAndRefusesProfilesUntilOpen() {
        val container = container()
        assertFalse(container.isDatabaseOpen())
        assertEquals("medsilo.db", container.databaseFileName())
        assertEquals(listOf("default"), container.people().map { it.id })
        val error = runCatching { container.profiles }.exceptionOrNull()
        assertTrue(error is IllegalStateException)
    }

    @Test
    fun openCreatesTheProfileAndCloseEvictsTheKey() = runBlocking {
        val container = container()
        assertTrue(container.keys.provision("1234", "ABCD-1234-EFGH-5678"))
        container.openDatabase()
        container.openDatabase()
        assertEquals(1, opened.size)
        assertEquals("medsilo.db" to 32, opened.single())
        assertTrue(container.isDatabaseOpen())
        assertEquals("Me", container.profiles.ensure("default", "ignored").displayName)
        container.closeDatabase()
        assertFalse(container.isDatabaseOpen())
        assertFalse(container.keys.isSessionOpen())
        container.closeDatabase()
    }

    @Test
    fun openFailureClosesTheDatabaseAndRethrows() {
        val container = container()
        container.keys.provision("1234", "ABCD-1234-EFGH-5678")
        failOpen = true
        val error = runCatching { container.openDatabase() }.exceptionOrNull()
        assertTrue(error is IllegalStateException)
        assertFalse(container.isDatabaseOpen())
    }

    @Test
    fun unreadableDatabaseClosesTheHandleAndRethrows() {
        val container = AppContainer(application, prefs) { _, _ ->
            Room.inMemoryDatabaseBuilder(application, MedsiloDatabase::class.java)
                .openHelperFactory(WrongKeyFactory)
                .build()
        }
        container.keys.provision("1234", "ABCD-1234-EFGH-5678")
        val error = runCatching { container.openDatabase() }.exceptionOrNull()
        assertEquals("file is not a database", error?.message)
        assertFalse(container.isDatabaseOpen())
    }

    @Test
    fun switchingPeopleUsesSeparateFilesAndPreferenceNamespaces() {
        val container = container()
        assertEquals("anna", container.createPerson("Anna")?.id)
        assertNull(container.createPerson("Anna"))
        assertFalse(container.switchPerson("ghost"))
        assertTrue(container.switchPerson("default"))
        assertTrue(container.keys.provision("1234", "ABCD-1234-EFGH-5678"))
        assertTrue(container.switchPerson("anna"))
        assertEquals("medsilo-anna.db", container.databaseFileName())
        assertFalse(container.keys.isSessionOpen())
        assertTrue(container.keys.provision("5678", "WXYZ-1234-EFGH-5678"))
        assertTrue(prefs.contains("sqlcipher_wrap_pin"))
        assertTrue(prefs.contains("person.anna.sqlcipher_wrap_pin"))
        container.openDatabase()
        assertEquals("medsilo-anna.db", opened.last().first)
        assertEquals("anna", runBlocking { container.profiles.ensure("anna", "x") }.id)
    }

    @Test
    fun theActivePersonSurvivesAProcessRestart() {
        val first = container()
        first.createPerson("Anna")
        first.switchPerson("anna")
        assertEquals("anna", container().personSelection.id)
        prefs.edit().putString("active_person", "ghost").commit()
        assertEquals("default", container().personSelection.id)
        prefs.edit().putString("active_person", "default").commit()
        assertEquals("default", container().personSelection.id)
        prefs.edit().putString("active_person", " ").commit()
        assertEquals("default", container().personSelection.id)
    }

    @Test
    fun peopleSourceDelegatesToTheContainer() {
        val container = container()
        val source = com.pirlruc.medsilo.ui.home.ContainerPeople(container)
        assertEquals("default", source.activeId())
        assertEquals("anna", source.create("Anna")?.id)
        assertEquals(listOf("default", "anna"), source.people().map { it.id })
        assertTrue(source.switchTo("anna"))
        assertEquals("anna", source.activeId())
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
