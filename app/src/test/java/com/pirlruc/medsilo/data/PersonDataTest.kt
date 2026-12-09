package com.pirlruc.medsilo.data

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.pirlruc.medsilo.data.local.MedsiloDatabase
import com.pirlruc.medsilo.data.local.PersonProfileEntity
import com.pirlruc.medsilo.domain.person.PersonRegistry
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class PersonDataTest {
    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var database: MedsiloDatabase

    @Before
    fun open() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        database = Room.inMemoryDatabaseBuilder(context, MedsiloDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun close() {
        database.close()
    }

    @Test
    fun missingRegistryFileIsTheOwnerAlone() {
        val directory = PersonDirectory(folder.root)
        assertEquals(listOf(PersonRegistry.DEFAULT_ID), directory.read().map { it.id })
        assertFalse(File(folder.root, PersonRegistry.REGISTRY_FILE).exists())
    }

    @Test
    fun createPersistsAndRejectsDuplicatesAndEmptyNames() {
        val directory = PersonDirectory(File(folder.root, "nested"))
        val anna = directory.prepare("Anna")
        assertEquals("medsilo-anna.db", anna?.fileName)
        assertTrue(directory.append(checkNotNull(anna)))
        assertNull(directory.prepare("anna"))
        assertNull(directory.prepare("   "))
        assertEquals(listOf("default", "anna"), PersonDirectory(File(folder.root, "nested")).read().map { it.id })
    }

    @Test
    fun removeDropsANonOwnerRowAndRefusesTheRest() {
        val directory = PersonDirectory(folder.root)
        directory.append(checkNotNull(directory.prepare("Anna")))
        assertFalse(directory.remove(PersonRegistry.DEFAULT_ID))
        assertFalse(directory.remove("ghost"))
        assertTrue(directory.remove("anna"))
        assertEquals(listOf("default"), directory.read().map { it.id })
    }

    @Test
    fun appendReportsAFailedWrite() {
        val blocker = folder.newFile("blocked")
        val directory = PersonDirectory(File(blocker, "sub"))
        assertFalse(directory.append(PersonRegistry.missing().first()))
    }

    @Test
    fun ensureCreatesTheProfileOnceAndKeepsEdits() = runBlocking {
        var now = 100L
        val repository = PersonProfileRepository(database.personProfileDao()) { now }
        val first = repository.ensure("anna", "Anna")
        assertEquals(PersonProfileEntity("anna", "Anna", null, 100L), first)
        assertTrue(repository.setBirthYear("anna", 1980))
        now = 200L
        val again = repository.ensure("anna", "Renamed")
        assertEquals("Anna", again.displayName)
        assertEquals(1980, again.birthYear)
        assertEquals(100L, again.createdAt)
        assertEquals(1, database.personProfileDao().count())
    }

    @Test
    fun birthYearIsValidatedAndCanBeCleared() = runBlocking {
        val repository = PersonProfileRepository(database.personProfileDao())
        assertFalse(repository.setBirthYear("ghost", 1990))
        repository.ensure("anna", "Anna")
        assertFalse(repository.setBirthYear("anna", 1800))
        assertFalse(repository.setBirthYear("anna", 2200))
        assertTrue(repository.setBirthYear("anna", 1990))
        assertTrue(repository.setBirthYear("anna", null))
        assertNull(database.personProfileDao().find("anna")?.birthYear)
        assertNotNull(database.personProfileDao().find("anna"))
    }
}
