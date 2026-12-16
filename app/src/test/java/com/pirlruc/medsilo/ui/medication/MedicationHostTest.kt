package com.pirlruc.medsilo.ui.medication

import android.app.Application
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.pirlruc.medsilo.data.csv.FakeCsvFiles
import com.pirlruc.medsilo.data.files.CaptureFiles
import com.pirlruc.medsilo.data.files.ImportSource
import com.pirlruc.medsilo.data.files.ThumbnailCache
import com.pirlruc.medsilo.data.health.FakeHealthReader
import com.pirlruc.medsilo.data.ocr.FakeRecognizer
import com.pirlruc.medsilo.data.ocr.LabScanner
import com.pirlruc.medsilo.data.ocr.PageRasterizer
import com.pirlruc.medsilo.domain.medication.DoseOutcome
import com.pirlruc.medsilo.domain.medication.DoseSlot
import com.pirlruc.medsilo.domain.medication.ScheduleExpander
import com.pirlruc.medsilo.ui.appointments.FakeAppointmentsData
import com.pirlruc.medsilo.ui.readings.FakeReadingsData
import com.pirlruc.medsilo.ui.records.FakeRecordsData
import com.pirlruc.medsilo.ui.records.RecordsHostAt
import com.pirlruc.medsilo.ui.records.RecordsSession
import com.pirlruc.medsilo.ui.records.RecordsTags
import com.pirlruc.medsilo.ui.reminders.FakeReminderAccess
import com.pirlruc.medsilo.ui.reminders.ReminderTags
import com.pirlruc.medsilo.ui.theme.MedsiloTheme
import java.io.File
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The medication routes inside the records host on the fake, the same path as `.maestro/medication_today.yaml`: add a
 * medicine with a daily schedule, log Taken today, see it in the history, add stock, see the refill date, delete.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "w411dp-h1600dp")
class MedicationHostTest {
    @get:Rule
    val compose = createComposeRule()

    private val context get() = ApplicationProvider.getApplicationContext<Application>()
    private val records = FakeRecordsData()
    private val data = FakeMedicationData(now = Instant::now)
    private var exits = 0
    private val access = FakeReminderAccess()

    private fun show(openToday: Boolean = false) {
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
            medications = data,
            reminderAccess = access,
            appointments = FakeAppointmentsData(),
        )
        compose.setContent { MedsiloTheme { RecordsHostAt(session, "Synthetic", {}, { exits += 1 }, openToday) } }
    }

    private fun waitFor(tag: String) {
        compose.waitUntil(5_000) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun click(tag: String) {
        waitFor(tag)
        compose.onNodeWithTag(tag).performScrollTo().performClick()
        compose.waitForIdle()
    }

    /** A click on a node with no scrolling parent to move: the top bar, a dialog, or a lazy list row already shown. */
    private fun clickInList(tag: String) {
        waitFor(tag)
        compose.onNodeWithTag(tag).performClick()
        compose.waitForIdle()
    }

    @Test
    fun aReminderTapOpensOnTodayWithTheListUnderneath() {
        show(openToday = true)
        waitFor(MedicationTags.TODAY_EMPTY)
        clickInList(RecordsTags.BACK)
        waitFor(RecordsTags.MEDICATIONS)
        assertEquals(0, exits)
    }

    @Test
    fun anOrdinaryOpenStartsOnTheList() {
        show()
        waitFor(RecordsTags.MEDICATIONS)
        assertTrue(compose.onAllNodesWithTag(MedicationTags.TODAY_EMPTY).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun aMedicineIsAddedScheduledLoggedStockedAndDeleted() {
        show()
        clickInList(RecordsTags.MEDICATIONS)
        waitFor(MedicationTags.EMPTY)
        clickInList(MedicationTags.ADD)
        compose.onNodeWithTag(MedicationTags.LABEL).performTextInput("Test tablet A")
        compose.onNodeWithTag(MedicationTags.UNIT).performTextInput("tablets")
        click(MedicationTags.SAVE)
        val med = data.medications.value.single()
        assertEquals("Test tablet A", med.label)

        // The saved medicine reopens as an existing one, so a schedule can be added.
        click(MedicationTags.SCHEDULE_ADD)
        click(MedicationTags.SCHEDULE_SAVE)
        val schedule = data.schedules.value.single()
        waitFor(MedicationTags.schedule(schedule.id))
        clickInList(RecordsTags.BACK)

        clickInList(MedicationTags.TODAY_OPEN)
        val today = ScheduleExpander.localDay(System.currentTimeMillis(), ZoneId.systemDefault())
        val slot = DoseSlot(schedule.id, today, 480)
        clickInList(MedicationTags.taken(slot))
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag(MedicationTags.status(slot)).fetchSemanticsNodes().any { node ->
                node.config.toString().contains("Taken")
            }
        }
        assertEquals(listOf(slot to DoseOutcome.TAKEN), data.logCalls)
        clickInList(RecordsTags.BACK)

        clickInList(MedicationTags.row(med.id))
        click(MedicationTags.HISTORY_OPEN)
        waitFor(MedicationTags.historyRow(data.logs.value.single().log.id))
        clickInList(RecordsTags.BACK)

        click(MedicationTags.STOCK_OPEN)
        waitFor(MedicationTags.AMOUNT)
        compose.onNodeWithTag(MedicationTags.AMOUNT).performTextInput("30")
        clickInList(MedicationTags.STOCK_SAVE)
        waitFor(MedicationTags.REFILL_DATE)
        clickInList(RecordsTags.BACK)

        click(MedicationTags.DELETE)
        clickInList(RecordsTags.CONFIRM_YES)
        waitFor(MedicationTags.EMPTY)
        assertEquals(listOf(med.id), data.deleted)
        clickInList(RecordsTags.BACK)
        waitFor(RecordsTags.MEDICATIONS)
        assertEquals(0, exits)
    }

    @Test
    fun theReminderSettingsOpenFromTheListAndFromTodaysRow() {
        access.exact = false
        show()
        clickInList(RecordsTags.MEDICATIONS)
        clickInList(ReminderTags.OPEN)
        waitFor(ReminderTags.EXACT_ALLOW)
        assertTrue(compose.onAllNodes(hasTestTag(ReminderTags.SCREEN) and hasAnyDescendant(hasText("Test tablet A"))).fetchSemanticsNodes().isEmpty())
        clickInList(RecordsTags.BACK)
        clickInList(MedicationTags.TODAY_OPEN)
        clickInList(ReminderTags.ATTENTION_OPEN)
        waitFor(ReminderTags.SCREEN)
        clickInList(RecordsTags.BACK)
        waitFor(MedicationTags.TODAY)
        access.exact = true
        clickInList(RecordsTags.BACK)
        clickInList(MedicationTags.TODAY_OPEN)
        waitFor(MedicationTags.TODAY_EMPTY)
        assertTrue(compose.onAllNodesWithTag(ReminderTags.ATTENTION).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun aVaultCloseWipesTheOpenMedicationScreen() {
        data.medications.value = listOf(MedSamples.tabletA)
        show()
        clickInList(RecordsTags.MEDICATIONS)
        waitFor(MedicationTags.row(MedSamples.MED_A))
        data.closeVault()
        waitFor(MedicationTags.CLOSED)
        assertTrue(compose.onAllNodes(hasTestTag(MedicationTags.LIST) and hasAnyDescendant(hasText("Test tablet A"))).fetchSemanticsNodes().isEmpty())
    }
}
