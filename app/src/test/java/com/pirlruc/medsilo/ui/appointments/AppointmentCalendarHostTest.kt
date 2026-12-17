package com.pirlruc.medsilo.ui.appointments

import android.Manifest
import android.app.Application
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.pirlruc.medsilo.data.csv.FakeCsvFiles
import com.pirlruc.medsilo.data.files.CaptureFiles
import com.pirlruc.medsilo.data.files.ImportSource
import com.pirlruc.medsilo.data.files.ThumbnailCache
import com.pirlruc.medsilo.data.health.FakeHealthReader
import com.pirlruc.medsilo.data.ocr.FakeRecognizer
import com.pirlruc.medsilo.data.ocr.LabScanner
import com.pirlruc.medsilo.data.ocr.PageRasterizer
import com.pirlruc.medsilo.domain.appointment.CalendarSection
import com.pirlruc.medsilo.domain.appointment.CalendarSection.Kind
import com.pirlruc.medsilo.ui.medication.FakeMedicationData
import com.pirlruc.medsilo.ui.readings.FakeReadingsData
import com.pirlruc.medsilo.ui.records.FakeRecordsData
import com.pirlruc.medsilo.ui.records.RecordSamples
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The calendar parts of the appointments flow inside the records host, on fake data: the hand-off and the share sheet
 * after the warning, the settings route with the real [SystemCalendarAccess] and its permission and settings launches,
 * and the way back from a visit record to its appointment.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "w411dp-h1600dp")
class AppointmentCalendarHostTest {
    @get:Rule
    val compose = createComposeRule()

    private val context get() = ApplicationProvider.getApplicationContext<Application>()
    private val records = FakeRecordsData()
    private val data = FakeAppointmentsData()
    private val calendar = data.calendar
    private val external = mutableListOf<Boolean>()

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
            appointmentClock = FakeAppointmentClock(),
        )
        compose.setContent { MedsiloTheme { RecordsHost(session, "Synthetic", { external += it }) {} } }
    }

    private fun waitFor(tag: String) {
        compose.waitUntil(5_000) { compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun waitUntil(condition: () -> Boolean) = compose.waitUntil(5_000, condition)

    private fun click(tag: String) {
        waitFor(tag)
        compose.onNodeWithTag(tag).performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun press(tag: String) {
        waitFor(tag)
        compose.onNodeWithTag(tag).performClick()
        compose.waitForIdle()
    }

    private fun openUpcoming() {
        data.appointments.value = listOf(AppointmentSamples.upcoming)
        show()
        click(RecordsTags.APPOINTMENTS)
        click(AppointmentTags.row(AppointmentSamples.UPCOMING_ID))
        waitFor(AppointmentTags.CALENDAR)
    }

    @Test
    fun theHandOffOpensTheCalendarAppAfterTheWarningAndRemembersIt() {
        calendar.section.value = CalendarSection(Kind.DIRECT_OFF)
        openUpcoming()
        click(AppointmentTags.CAL_OPEN_APP)
        press(AppointmentTags.CAL_WARNING_CONTINUE)
        waitUntil { "handedOff" in calendar.calls }
        assertEquals(true, external.first())
        assertEquals(listOf("reconcileOpen", "reconcile", "handedOff"), calendar.calls)
    }

    @Test
    fun anEventThatCameBackOpensInTheCalendarAppAndIsTriedAgain() {
        calendar.section.value = CalendarSection(Kind.STILL_IN_CALENDAR, holdsEvent = true, eventId = 42, canRetry = true)
        openUpcoming()
        click(AppointmentTags.CAL_OPEN_EVENT)
        waitUntil { external.contains(true) }
        assertTrue(compose.onAllNodesWithTag(AppointmentTags.CAL_WARNING).fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodesWithTag(AppointmentTags.CAL_NOTE).fetchSemanticsNodes().isEmpty())
        click(AppointmentTags.CAL_TRY_AGAIN)
        waitUntil { "tryAgain" in calendar.calls }
    }

    @Test
    fun theListOpensALeftoverEventInTheCalendarAppAndTriesItAgain() {
        calendar.leftovers.value = listOf(LeftoverView("uid-1", 42, null, false, null, stillThere = true))
        show()
        click(RecordsTags.APPOINTMENTS)
        click(AppointmentTags.leftoverOpen(0))
        waitUntil { external.contains(true) }
        click(AppointmentTags.leftoverTryAgain(0))
        waitUntil { "tryAgainLeftover=uid-1" in calendar.calls }
        assertTrue(compose.onAllNodesWithTag(AppointmentTags.LEFTOVER_NOTE).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun theFileGoesToTheShareSheetAfterTheWarning() {
        calendar.section.value = CalendarSection(Kind.DIRECT_OFF)
        calendar.exportOk()
        openUpcoming()
        click(AppointmentTags.CAL_SHARE)
        press(AppointmentTags.CAL_WARNING_CONTINUE)
        waitUntil { external.isNotEmpty() }
        assertTrue("export" in calendar.calls)
        assertTrue(compose.onAllNodesWithTag(AppointmentTags.CAL_NOTE).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun theSettingsAskForTheCalendarPermissionWhenItIsOff() {
        show()
        click(RecordsTags.APPOINTMENTS)
        press(AppointmentTags.CALENDAR_SETTINGS_OPEN)
        click(AppointmentTags.SETTINGS_SWITCH)
        waitUntil { external.contains(true) }
        waitFor(AppointmentTags.SETTINGS_ASKING)
        assertTrue(calendar.calls.none { it.startsWith("direct") })
    }

    @Test
    fun withThePermissionTheSettingsTurnOnPickAndTurnOff() {
        shadowOf(context).grantPermissions(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
        show()
        click(RecordsTags.APPOINTMENTS)
        press(AppointmentTags.CALENDAR_SETTINGS_OPEN)
        click(AppointmentTags.SETTINGS_SWITCH)
        click(AppointmentTags.calendar(9))
        waitUntil { "choose=9" in calendar.calls }
        click(AppointmentTags.SETTINGS_SWITCH)
        // Below API 33 the dialog offers the app's settings page, where access is removed by hand.
        press(AppointmentTags.CONFIRM_YES)
        waitUntil { external.contains(true) }
        waitUntil { "direct=false" in calendar.calls }
        val order = listOf("direct=true", "choose=9", "direct=false").map { calendar.calls.indexOf(it) }
        assertEquals(order.sorted(), order)
    }

    @Test
    fun aVisitRecordLeadsBackToItsAppointment() {
        data.appointments.value = listOf(AppointmentSamples.past)
        data.links.value = mapOf(AppointmentSamples.PAST_ID to "visit")
        records.records.value = listOf(RecordSamples.record(id = "visit"))
        show()
        click(RecordsTags.APPOINTMENTS)
        click(AppointmentTags.row(AppointmentSamples.PAST_ID))
        click(AppointmentTags.OPEN_RECORD)
        waitFor(RecordsTags.DETAIL)
        click(AppointmentTags.RECORD_FROM)
        waitFor(AppointmentTags.CALENDAR)
    }
}
