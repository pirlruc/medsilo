package com.pirlruc.medsilo.export

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.pirlruc.medsilo.domain.appointment.Appointment
import com.pirlruc.medsilo.domain.appointment.AppointmentStatus
import com.pirlruc.medsilo.domain.appointment.AppointmentTime
import com.pirlruc.medsilo.domain.appointment.EventLabels
import com.pirlruc.medsilo.domain.appointment.EventShare
import com.pirlruc.medsilo.domain.appointment.ReminderChoice
import com.pirlruc.medsilo.domain.export.ExportDestination
import com.pirlruc.medsilo.domain.export.WarningParagraph
import com.pirlruc.medsilo.domain.export.ics.IcsWriter
import com.pirlruc.medsilo.ui.records.resetFileProviderRoots
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class IcsExportTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val labels = EventLabels("Appointment", "With:")
    private lateinit var files: ExportFiles
    private lateinit var ics: IcsExport

    @Before
    fun setUp() {
        resetFileProviderRoots()
        File(context.cacheDir, "export").deleteRecursively()
        files = ExportFiles(context, File(context.cacheDir, "export"))
        ics = IcsExport(files, IcsWriter { 1_800_000_000_000L })
    }

    private fun appointment(share: EventShare = EventShare(), status: AppointmentStatus = AppointmentStatus.PLANNED) = Appointment(
        id = "a1",
        icsUid = "6f1c9a7e-2b44-4d1e-9a51-0c2f5b7d8e90",
        time = AppointmentTime.Timed(LocalDate.of(2026, 12, 18), 570, 30, ZoneId.of("Europe/Lisbon")),
        reason = "Synthetic check-up",
        provider = "Clinic A",
        place = "Room 4",
        prepNotes = "Bring the synthetic list",
        status = status,
        share = share,
        reminder = ReminderChoice.ONE_HOUR,
        revision = 2,
        createdAt = 1,
        updatedAt = 1,
    )

    @After
    fun tearDown() {
        // FileProvider caches its roots statically; leave none behind for tests that make their own capture URIs.
        resetFileProviderRoots()
    }

    @Test
    fun theWarningForAFileIsAShareWithOnlyTheDefaultTitleAndNoReminderLine() {
        val warning = ics.warning(appointment(), labels)
        assertEquals(ExportDestination.SHARE, warning.destination)
        assertEquals(listOf("Appointment"), warning.preview)
        assertEquals(listOf(WarningParagraph.SHARE_COPY), warning.paragraphs)
        assertNull(warning.calendarName)
    }

    @Test
    fun theWarningListsExactlyTheLinesThatTheFileHolds() = runTest {
        val subject = appointment(EventShare(reason = true, place = true, notes = true))
        val warning = ics.warning(subject, labels)
        assertEquals(listOf("Synthetic check-up", "Room 4", "Bring the synthetic list"), warning.preview)
        val text = String(ics.export(subject, labels, backgroundScope).file.readBytes(), Charsets.UTF_8)
        warning.preview!!.forEach { assertTrue(it, "$it\r\n" in text) }
        assertFalse("Clinic A" in text)
        assertFalse("VALARM" in text)
        assertTrue("UID:6f1c9a7e-2b44-4d1e-9a51-0c2f5b7d8e90\r\n" in text)
    }

    @Test
    fun exportWritesTheNeutralNameInsideTheExportFolder() = runTest {
        val export = ics.export(appointment(), labels, backgroundScope)
        assertEquals("event.ics", export.file.name)
        assertEquals(File(context.cacheDir, "export"), export.file.parentFile!!.parentFile)
        assertTrue(files.hasFiles())
    }

    @Test
    fun aCancelledAppointmentCannotBeExportedAndLeavesNoFile() = runTest {
        assertThrows(IllegalArgumentException::class.java) { ics.export(appointment(status = AppointmentStatus.CANCELLED), labels, backgroundScope) }
        assertFalse(files.hasFiles())
    }
}
