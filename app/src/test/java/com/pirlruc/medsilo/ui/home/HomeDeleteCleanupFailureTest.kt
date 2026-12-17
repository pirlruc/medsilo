package com.pirlruc.medsilo.ui.home

import android.app.Application
import android.database.sqlite.SQLiteException
import com.pirlruc.medsilo.PersonCreation
import com.pirlruc.medsilo.calendar.CalendarPort
import com.pirlruc.medsilo.calendar.CleanupHost
import com.pirlruc.medsilo.calendar.CleanupResult
import com.pirlruc.medsilo.calendar.FakeCalendarPort
import com.pirlruc.medsilo.calendar.PersonCalendarCleanup
import com.pirlruc.medsilo.calendar.PersonDatabaseReader
import com.pirlruc.medsilo.calendar.PersonLinks
import com.pirlruc.medsilo.domain.appointment.CalendarLink
import com.pirlruc.medsilo.domain.appointment.EventHash
import com.pirlruc.medsilo.domain.appointment.LinkState
import com.pirlruc.medsilo.domain.appointment.WrittenValues
import com.pirlruc.medsilo.domain.person.PersonRecord
import com.pirlruc.medsilo.domain.person.PersonRegistry
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** M2: a provider or database exception inside the real cleanup must not crash Home or stop the delete. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class HomeDeleteCleanupFailureTest {
    private val file = File.createTempFile("person", ".db").apply { writeBytes(byteArrayOf(1)) }
    private val job = Job()

    @Before
    fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tidy() {
        Dispatchers.resetMain()
        job.cancel()
        file.delete()
    }

    private val host = object : CleanupHost {
        override fun ready(id: String) = true

        override fun scope() = CoroutineScope(job + Dispatchers.IO)

        override fun retiredJobs(id: String): List<Job> = emptyList()

        override fun openWriter(id: String) = null

        override fun databaseFile(id: String) = file

        override fun recordsIntact(id: String) = true

        override fun personKeyCopy(id: String): ByteArray? = byteArrayOf(1)
    }

    private class Source(private val cleanup: PersonCalendarCleanup) : PeopleSource {
        val rows = mutableListOf(PersonRegistry.owner())
        val deleted = CompletableDeferred<String>()

        override fun people(): List<PersonRecord> = rows.toList()

        override fun activeId(): String = "default"

        override fun create(name: String): PersonCreation {
            val created = PersonRecord("anna", PersonRegistry.fileName("anna"), name)
            rows += created
            return PersonCreation.Created(created)
        }

        override fun switchTo(id: String): Boolean = true

        override fun available(id: String): Boolean = true

        override fun delete(id: String): Boolean {
            rows.removeAll { it.id == id }
            deleted.complete(id)
            return true
        }

        override suspend fun cleanUp(id: String): CleanupResult = cleanup.run(id)
    }

    private fun managedLink(port: FakeCalendarPort) = CalendarLink(
        appointmentId = "a", state = LinkState.LINKED, eventUid = "uid-a", retiredUids = emptyList(), calendarId = 1,
        fingerprint = port.calendars.first().fingerprint, eventId = 50, syncId = null, writtenRevision = null,
        written = WrittenValues(1, 10, 20, false, "UTC", EventHash.of("t", null, null)), consentedTextHash = null, notices = 0, changedAt = 0,
    )

    private fun deleteAnna(cleanup: PersonCalendarCleanup): Source {
        val source = Source(cleanup)
        val model = HomeViewModel(source)
        model.onEvent(HomeEvent.Add("Anna"))
        model.onEvent(HomeEvent.Delete("anna"))
        runBlocking { withTimeout(10_000) { source.deleted.await() } }
        assertEquals(listOf("default"), source.rows.map { it.id })
        return source
    }

    @Test
    fun aReaderThatThrowsADatabaseErrorStillLetsThePersonBeDeleted() {
        val reader = PersonDatabaseReader { _, _ -> throw SQLiteException("disk I/O error") }
        val source = deleteAnna(PersonCalendarCleanup(host, reader, FakeCalendarPort(), { true }))
        assertTrue(source.deleted.isCompleted)
    }

    @Test
    fun aProviderThatThrowsADatabaseErrorStillLetsThePersonBeDeleted() {
        val fake = FakeCalendarPort()
        val port = object : CalendarPort by fake {
            override fun deleteOwn(eventId: Long, eventUid: String): Int = throw SQLiteException("disk I/O error")
        }
        val reader = PersonDatabaseReader { _, _ -> PersonLinks(true, listOf(managedLink(fake))) }
        val source = deleteAnna(PersonCalendarCleanup(host, reader, port, { true }))
        assertTrue(source.deleted.isCompleted)
        assertEquals(1, fake.count("available"))
    }
}
