package com.pirlruc.medsilo.ui.appointments

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.pirlruc.medsilo.calendar.CalendarPortException
import com.pirlruc.medsilo.calendar.WriterRig
import com.pirlruc.medsilo.domain.appointment.CalendarSection
import com.pirlruc.medsilo.domain.appointment.DirectGate
import com.pirlruc.medsilo.domain.appointment.EventShare
import com.pirlruc.medsilo.domain.export.ics.IcsWriter
import com.pirlruc.medsilo.export.ExportFiles
import com.pirlruc.medsilo.export.IcsExport
import com.pirlruc.medsilo.ui.records.resetFileProviderRoots
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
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

/** [WriterCalendar] over a real [com.pirlruc.medsilo.calendar.CalendarWriter], an in-memory database and a fake provider. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class WriterCalendarTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val context: Application = ApplicationProvider.getApplicationContext()
    private lateinit var rig: WriterRig
    private lateinit var calendar: WriterCalendar

    @Before
    fun open() {
        resetFileProviderRoots()
        rig = WriterRig()
        calendar = calendarOver(ExportFiles(context, File(context.cacheDir, "export")))
    }

    @After
    fun close() = rig.close()

    private fun calendarOver(files: ExportFiles) = WriterCalendar(
        rig.repo,
        rig.writer,
        rig.port,
        { rig.labels },
        IcsExport(files, IcsWriter { 1_800_000_000_000L }),
        CoroutineScope(rig.job + Dispatchers.IO),
        Dispatchers.Unconfined,
    )

    @Test
    fun theSettingAndTheOwnedCalendarsReadThroughTheWriter(): Unit = runBlocking {
        assertEquals(CalendarSettingView(), calendar.observeSetting().first())
        assertEquals(rig.labels, calendar.labels())
        assertEquals(CalendarOutcome.Done, calendar.setDirectEnabled(true))
        assertEquals(listOf(1L, 2L), calendar.ownedCalendars().map { it.id })
        assertTrue(calendar.ownedCalendars().all { it.onPhoneOnly })
        assertEquals(CalendarOutcome.NotFound, calendar.chooseCalendar(99))
        assertEquals(CalendarOutcome.Done, calendar.chooseCalendar(2))
        val setting = calendar.observeSetting().first()
        assertEquals(2L, setting.calendarId)
        assertEquals("Synthetic 2", setting.displayName)
        assertEquals("synthetic2", setting.accountName)
        assertTrue(setting.directEnabled)
        assertTrue(setting.onPhoneOnly)
        assertEquals(rig.port.calendars[1].fingerprint, setting.fingerprint)
    }

    @Test
    fun theProviderIsAvailableOnlyWhenItAnswersYes(): Unit = runBlocking {
        assertTrue(calendar.providerAvailable())
        rig.port.present = false
        assertFalse(calendar.providerAvailable())
        rig.port.present = true
        rig.port.failWith = CalendarPortException.Kind.NO_PERMISSION
        assertFalse(calendar.providerAvailable())
    }

    @Test
    fun eachWriteIsOneWriterCallAndItsResultReadsAsAnOutcome(): Unit = runBlocking {
        val id = rig.create()
        assertEquals(CalendarOutcome.NotReady(DirectGate.DIRECT_OFF), calendar.add(id, rig.hashOf(id)))
        rig.enable()
        assertEquals(CalendarSection.Kind.NOT_ADDED, calendar.observeSection(id).first()?.kind)
        assertEquals(CalendarOutcome.Done, calendar.add(id, rig.hashOf(id)))
        assertEquals(CalendarSection.Kind.LINKED, calendar.observeSection(id).first()?.kind)
        assertEquals(CalendarOutcome.Done, calendar.reconcile(id))
        rig.retime(id, 700)
        assertEquals(CalendarOutcome.Done, calendar.onSaved(id))
        rig.reshare(id, EventShare(reason = true))
        assertEquals(CalendarOutcome.NeedsConfirmation, calendar.onSaved(id))
        assertEquals(CalendarOutcome.Done, calendar.confirmUpdate(id, rig.hashOf(id)))
        assertEquals("Synthetic check-up", rig.port.events.single().title)
        assertEquals(CalendarOutcome.Removed(0, 0), calendar.remove(id))
        assertTrue(rig.port.events.isEmpty())
        assertEquals(CalendarOutcome.NotFound, calendar.remove("missing"))
    }

    @Test
    fun aPendingTextIsRemovedThenAddedAgainAndAFailedRemovalStops(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        assertEquals(CalendarOutcome.Done, calendar.confirmPending(id, rig.hashOf(id)))
        assertEquals(1, rig.port.events.size)
        assertEquals(CalendarOutcome.Done, calendar.confirmPending(id, rig.hashOf(id)))
        assertEquals(1, rig.port.events.size)
        rig.port.failWith = CalendarPortException.Kind.FAILED
        val inserts = rig.port.count("insert")
        assertFalse(calendar.confirmPending(id, rig.hashOf(id)) == CalendarOutcome.Done)
        assertEquals(inserts, rig.port.count("insert"))
    }

    @Test
    fun removeAllRemovesEveryEventAndCountsWhatCouldNotBe(): Unit = runBlocking {
        assertEquals(RemoveAllReport(0, 0, 0, 0), calendar.removeAll())
        rig.enable()
        val first = rig.create()
        val second = rig.create()
        rig.create()
        calendar.add(first, rig.hashOf(first))
        calendar.add(second, rig.hashOf(second))
        assertEquals(2, rig.port.events.size)
        val report = calendar.removeAll()
        assertEquals(2, report.removed)
        assertFalse(report.hasProblems)
        assertTrue(rig.port.events.isEmpty())

        calendar.add(first, rig.hashOf(first))
        rig.port.failWith = CalendarPortException.Kind.FAILED
        assertTrue(calendar.removeAll().hasProblems)
        rig.port.failWith = null
        rig.granted = false
        assertEquals(1, calendar.removeAll().notReady)
    }

    @Test
    fun anIcsFileIsMadeOnlyForAPlannedAppointmentAndAFailedWriteLeavesNothing(): Unit = runBlocking {
        val id = rig.create()
        val export = calendar.exportIcs(id)
        assertNotNull(export)
        assertTrue(export!!.file.readText().contains("BEGIN:VEVENT"))
        assertFalse(export.file.readText().contains("VALARM"))
        assertNull(calendar.exportIcs("missing"))
        val current = rig.repo.observe(id).first()!!
        rig.repo.cancel(id, current.revision)
        assertNull(calendar.exportIcs(id))

        val blocker = folder.newFile("not-a-folder")
        val broken = calendarOver(ExportFiles(context, File(blocker, "export")))
        assertNull(broken.exportIcs(rig.create()))
    }
}
