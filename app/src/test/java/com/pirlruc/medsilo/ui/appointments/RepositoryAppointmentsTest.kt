package com.pirlruc.medsilo.ui.appointments

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.pirlruc.medsilo.calendar.CalendarWriter
import com.pirlruc.medsilo.calendar.FakeCalendarPort
import com.pirlruc.medsilo.data.AppointmentRepository
import com.pirlruc.medsilo.data.AppointmentSaveResult
import com.pirlruc.medsilo.data.RecordRepository
import com.pirlruc.medsilo.data.Vault
import com.pirlruc.medsilo.data.VisitSaveResult
import com.pirlruc.medsilo.data.files.AttachmentStore
import com.pirlruc.medsilo.data.files.DecryptedPdf
import com.pirlruc.medsilo.data.files.FileFixtures
import com.pirlruc.medsilo.data.local.MedsiloDatabase
import com.pirlruc.medsilo.domain.appointment.AppointmentDraft
import com.pirlruc.medsilo.domain.appointment.AppointmentStatus
import com.pirlruc.medsilo.domain.appointment.AppointmentTime
import com.pirlruc.medsilo.domain.appointment.EventLabels
import com.pirlruc.medsilo.domain.appointment.VisitRecord
import com.pirlruc.medsilo.runIgnoringFailure
import com.pirlruc.medsilo.ui.records.RepositoryRecords
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** [RepositoryAppointments] forwards every call to a real repository on an in-memory database. Synthetic data only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class RepositoryAppointmentsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val context: Application = ApplicationProvider.getApplicationContext()
    private val database = Room.inMemoryDatabaseBuilder(context, MedsiloDatabase::class.java).allowMainThreadQueries().build()
    private val job = SupervisorJob()
    private val vault = Vault(CoroutineScope(job + Dispatchers.IO))
    private val repository = AppointmentRepository(database, vault)
    private val port = FakeCalendarPort()
    private val writer = CalendarWriter(database, vault, port, { true }, { EventLabels("Appointment", "With:") })
    private val data = RepositoryAppointments(repository, writer, FakeAppointmentsData().calendar)

    @After
    fun close() {
        job.cancel()
        runIgnoringFailure { database.close() }
    }

    private fun draft(reason: String) = AppointmentDraft(AppointmentTime.Timed(AppointmentSamples.TODAY, 600, 30, AppointmentSamples.LISBON), reason = reason)

    @Test
    fun everyCallReachesTheRepository() = runBlocking {
        val created = data.create(draft("Synthetic check-up")) as AppointmentSaveResult.Saved
        val other = data.create(draft("Synthetic eye exam")) as AppointmentSaveResult.Saved
        assertEquals(2, data.observeList("").first().size)
        assertEquals(listOf(other.id), data.observeList("eye").first().map { it.id })
        assertEquals(AppointmentSaveResult.Saved(created.id, 2), data.update(created.id, 1, draft("Synthetic review")))
        assertEquals("Synthetic review", data.observe(created.id).first()?.reason)
        assertEquals(AppointmentSaveResult.Saved(created.id, 3), data.cancel(created.id, 2))
        assertEquals(AppointmentStatus.CANCELLED, data.observe(created.id).first()?.status)
        assertFalse(data.observeDirectMode().first())
        writer.setDirectEnabled(true)
        assertTrue(data.observeDirectMode().first())
        assertNull(data.observeRecordOf(created.id).first())
        assertEquals(emptySet<String>(), data.observeLinked().first())

        val dirs = FileFixtures.dirs(folder.root)
        val records = RepositoryRecords(
            RecordRepository(database, AttachmentStore(dirs, { FileFixtures.key }, heifAllowed = true), DecryptedPdf(dirs.view), "default", vault),
        )
        val appointment = data.observe(created.id).first()!!
        val visit = records.saveFromAppointment(VisitRecord.draftFor(appointment, "Visit"), created.id) as VisitSaveResult.Saved
        assertEquals(visit.id, data.observeRecordOf(created.id).first())
        assertEquals(setOf(created.id), data.observeLinked().first())

        assertEquals(DeleteOutcome.DELETED, data.delete(created.id))
        assertEquals(DeleteOutcome.MISSING, data.delete(created.id))
        assertEquals(emptySet<String>(), data.observeLinked().first())
        assertEquals(listOf(other.id), data.observeList("").first().map { it.id })
    }

    @Test
    fun aDeleteGoesThroughTheWriterSoTheEventLeavesTheCalendarFirst() = runBlocking {
        writer.setDirectEnabled(true)
        writer.chooseCalendar(port.calendars.first())
        val id = (data.create(draft("Synthetic check-up")) as AppointmentSaveResult.Saved).id
        val text = com.pirlruc.medsilo.domain.appointment.EventText.of(data.observe(id).first()!!, EventLabels("Appointment", "With:"))
        writer.add(id, text.hash())
        assertEquals(1, port.events.size)
        assertEquals(DeleteOutcome.DELETED, data.delete(id))
        assertEquals(0, port.events.size)
        assertNull(data.observe(id).first())
    }

    @Test
    fun aDeleteThatCannotReachTheCalendarKeepsTheAppointmentUntilTheOptionToDeleteAnyway() = runBlocking {
        writer.setDirectEnabled(true)
        writer.chooseCalendar(port.calendars.first())
        val id = (data.create(draft("Synthetic check-up")) as AppointmentSaveResult.Saved).id
        val text = com.pirlruc.medsilo.domain.appointment.EventText.of(data.observe(id).first()!!, EventLabels("Appointment", "With:"))
        writer.add(id, text.hash())
        writer.setDirectEnabled(false)
        assertEquals(DeleteOutcome.CALENDAR_BLOCKED, data.delete(id))
        assertEquals(1, port.events.size)
        assertEquals(id, data.observe(id).first()?.id)
        assertEquals(DeleteOutcome.DELETED, data.deleteAnyway(id))
        assertEquals(DeleteOutcome.MISSING, data.deleteAnyway(id))
        assertEquals(1, port.events.size)
        assertNull(data.observe(id).first())
    }

    @Test
    fun theVaultCloseReachesTheScreens() {
        val closed = CountDownLatch(1)
        val handle = data.onVaultClosed { closed.countDown() }
        job.cancel()
        assertTrue(closed.await(5, TimeUnit.SECONDS))
        handle.dispose()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun theSystemClockTicksAtOnceAndThenEveryPeriod() = runTest {
        val clock = SystemAppointmentClock()
        val before = Instant.now()
        assertFalse(clock.now().isBefore(before))
        assertEquals(ZoneId.systemDefault(), clock.zone())
        val start = testScheduler.currentTime
        assertEquals(3, clock.ticks().take(3).toList().size)
        assertEquals(Duration.ofMinutes(2).toMillis(), testScheduler.currentTime - start)
    }
}
