package com.pirlruc.medsilo.ui.appointments

import android.app.Application
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.pirlruc.medsilo.data.VisitSaveResult
import com.pirlruc.medsilo.data.csv.FakeCsvFiles
import com.pirlruc.medsilo.data.files.CaptureFiles
import com.pirlruc.medsilo.data.files.ImportSource
import com.pirlruc.medsilo.data.files.ThumbnailCache
import com.pirlruc.medsilo.data.health.FakeHealthReader
import com.pirlruc.medsilo.data.ocr.FakeRecognizer
import com.pirlruc.medsilo.data.ocr.LabScanner
import com.pirlruc.medsilo.data.ocr.PageRasterizer
import com.pirlruc.medsilo.domain.appointment.AppointmentStatus
import com.pirlruc.medsilo.domain.record.RecordDetails
import com.pirlruc.medsilo.ui.medication.FakeMedicationData
import com.pirlruc.medsilo.ui.readings.FakeReadingsData
import com.pirlruc.medsilo.ui.records.FakeRecordsData
import com.pirlruc.medsilo.ui.records.FormField
import com.pirlruc.medsilo.ui.records.RecordsHost
import com.pirlruc.medsilo.ui.records.RecordsSession
import com.pirlruc.medsilo.ui.records.RecordsTags
import com.pirlruc.medsilo.ui.reminders.FakeReminderAccess
import com.pirlruc.medsilo.ui.theme.MedsiloTheme
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The appointments part of the records section on fake data: the section button, add, edit, cancel, delete and "Record this visit". */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "w411dp-h1600dp")
class AppointmentHostTest {
    @get:Rule
    val compose = createComposeRule()

    private val context get() = ApplicationProvider.getApplicationContext<Application>()
    private val records = FakeRecordsData()
    private val data = FakeAppointmentsData()
    private val clock = FakeAppointmentClock()
    private var exits = 0

    private fun show() {
        val session = RecordsSession(
            key = records,
            personId = "default",
            data = records,
            importer = { ImportSource(3, null) { byteArrayOf(1, 2, 3).inputStream() } },
            capture = CaptureFiles(context, File(context.cacheDir, "capture")),
            thumbnails = ThumbnailCache(),
            scanner = LabScanner(records, PageRasterizer(records, Dispatchers.IO) { null }, FakeRecognizer(), Semaphore(1)),
            readings = FakeReadingsData(),
            health = FakeHealthReader(),
            csvFiles = FakeCsvFiles(),
            medications = FakeMedicationData(),
            reminderAccess = FakeReminderAccess(),
            appointments = data,
            appointmentClock = clock,
        )
        compose.setContent { MedsiloTheme { RecordsHost(session, "Synthetic", {}) { exits += 1 } } }
    }

    private fun waitFor(tag: String) {
        compose.waitUntil(5_000) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun click(tag: String) {
        waitFor(tag)
        compose.onNodeWithTag(tag).performScrollTo().performClick()
        compose.waitForIdle()
    }

    /** A click on a node that is not in a scrolling column: the top bar, a dialog button or a floating button. */
    private fun press(tag: String) {
        waitFor(tag)
        compose.onNodeWithTag(tag).performClick()
        compose.waitForIdle()
    }

    private fun type(tag: String, text: String) {
        waitFor(tag)
        compose.onNodeWithTag(tag).performScrollTo().performTextInput(text)
    }

    @Test
    fun addEditCancelAndDeleteAnAppointment() {
        show()
        click(RecordsTags.APPOINTMENTS)
        waitFor(AppointmentTags.EMPTY)
        press(AppointmentTags.ADD)
        type(AppointmentTags.REASON, "Synthetic dentist")
        click(AppointmentTags.SAVE)
        // A new appointment opens as its detail.
        waitFor(AppointmentTags.CALENDAR)
        val id = data.appointments.value.single().id
        press(RecordsTags.BACK)
        click(AppointmentTags.row(id))
        press(AppointmentTags.EDIT_OPEN)
        type(AppointmentTags.PLACE, "Example Street")
        click(AppointmentTags.SAVE)
        waitFor(AppointmentTags.CALENDAR)
        assertEquals("Example Street", data.appointments.value.single().place)
        click(AppointmentTags.CANCEL)
        press(AppointmentTags.CONFIRM_YES)
        waitFor(AppointmentTags.CANCELLED)
        assertEquals(AppointmentStatus.CANCELLED, data.appointments.value.single().status)
        click(AppointmentTags.DELETE)
        press(AppointmentTags.CONFIRM_YES)
        waitFor(AppointmentTags.EMPTY)
        assertEquals(listOf(id), data.deleted)
        press(RecordsTags.BACK)
        waitFor(RecordsTags.LIST)
        assertEquals(0, exits)
    }

    @Test
    fun recordThisVisitPrefillsAConsultationAndLinksIt() {
        data.appointments.value = listOf(AppointmentSamples.past)
        show()
        click(RecordsTags.APPOINTMENTS)
        click(AppointmentTags.row(AppointmentSamples.PAST_ID))
        click(AppointmentTags.RECORD_VISIT)
        waitFor(RecordsTags.field(FormField.TITLE))
        press(RecordsTags.SAVE)
        waitFor(RecordsTags.DETAIL)
        val (draft, appointmentId) = records.visits.single()
        assertEquals(AppointmentSamples.PAST_ID, appointmentId)
        assertEquals("Synthetic follow-up", draft.title)
        assertEquals("Example Health Centre", draft.provider)
        assertEquals(AppointmentSamples.past.time.date.toEpochDay(), draft.dateEpochDay)
        assertTrue(draft.details is RecordDetails.Consultation)
        // The repository links them; the fake does it by hand.
        data.links.value = mapOf(AppointmentSamples.PAST_ID to "visit")
        press(RecordsTags.BACK)
        click(AppointmentTags.OPEN_RECORD)
        waitFor(RecordsTags.DETAIL)
    }

    @Test
    fun aVisitSavedWithoutItsLinkSaysSoBeforeItLeaves() {
        data.appointments.value = listOf(AppointmentSamples.past)
        records.visitResult = VisitSaveResult.SavedWithoutLink("visit")
        show()
        click(RecordsTags.APPOINTMENTS)
        click(AppointmentTags.row(AppointmentSamples.PAST_ID))
        click(AppointmentTags.RECORD_VISIT)
        press(RecordsTags.SAVE)
        waitFor(RecordsTags.UNLINKED)
        press(RecordsTags.SAVE)
        assertEquals(1, records.visits.size)
        click(RecordsTags.UNLINKED_OK)
        waitFor(RecordsTags.DETAIL)
    }
}
