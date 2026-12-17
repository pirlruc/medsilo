package com.pirlruc.medsilo.ui.appointments

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.pirlruc.medsilo.domain.appointment.AppointmentBuckets
import com.pirlruc.medsilo.domain.appointment.ReminderChoice
import com.pirlruc.medsilo.ui.records.Load
import com.pirlruc.medsilo.ui.records.RecordsTags
import com.pirlruc.medsilo.ui.theme.MedsiloTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Every control of the appointment screens emits its event; every state shows its tag. Synthetic data only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "w411dp-h2000dp")
class AppointmentScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private val zone = AppointmentSamples.LISBON

    private fun show(content: @Composable () -> Unit) {
        compose.setContent { MedsiloTheme { content() } }
    }

    private fun click(tag: String) {
        compose.onNodeWithTag(tag).performScrollTo().performClick()
        compose.waitForIdle()
    }

    /** A click on a node outside a scrolling column: a floating button, the top bar or a dialog. */
    private fun press(tag: String) {
        compose.onNodeWithTag(tag).performClick()
        compose.waitForIdle()
    }

    private fun exists(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true).assertExists()

    private fun missing(tag: String) = assertTrue(compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isEmpty())

    // List

    private val listEvents = mutableListOf<AppointmentListEvent>()
    private val opened = mutableListOf<String>()
    private var adds = 0
    private var backs = 0

    private fun content(vararg appointments: com.pirlruc.medsilo.domain.appointment.Appointment, linked: Set<String> = emptySet()) = AppointmentListContent(AppointmentBuckets.split(appointments.toList(), AppointmentSamples.NOW, zone), linked, zone)

    private fun list(state: AppointmentListUiState) = show {
        AppointmentListScreen(state, { listEvents += it }, AppointmentListNavigation({ adds++ }, { opened += it }, { backs++ }))
    }

    @Test
    fun theListShowsBothBucketsWithBadgesAndLeadsToDetailAddAndBack() {
        list(
            AppointmentListUiState.Open(
                content = Load.Ready(
                    content(AppointmentSamples.upcoming, AppointmentSamples.cancelled, AppointmentSamples.otherZone, AppointmentSamples.past, linked = setOf(AppointmentSamples.PAST_ID)),
                ),
            ),
        )
        exists(AppointmentTags.UPCOMING)
        exists(AppointmentTags.PAST)
        compose.onNodeWithText("Cancelled").assertExists()
        compose.onNodeWithText("Visit recorded").assertExists()
        compose.onNodeWithText("Time in America/Sao Paulo").assertExists()
        click(AppointmentTags.row(AppointmentSamples.PAST_ID))
        press(AppointmentTags.ADD)
        press(RecordsTags.BACK)
        compose.onNodeWithTag(AppointmentTags.SEARCH).performTextInput("eye")
        assertEquals(listOf(AppointmentSamples.PAST_ID), opened)
        assertEquals(1 to 1, adds to backs)
        assertEquals(listOf<AppointmentListEvent>(AppointmentListEvent.Search("eye")), listEvents)
    }

    @Test
    fun eachEmptyBucketSaysSo() {
        list(AppointmentListUiState.Open(content = Load.Ready(content(AppointmentSamples.past))))
        exists(AppointmentTags.EMPTY_UPCOMING)
        missing(AppointmentTags.EMPTY_PAST)
    }

    @Test
    fun anEmptyListAndAnEmptySearchDiffer() {
        list(AppointmentListUiState.Open(content = Load.Ready(content())))
        exists(AppointmentTags.EMPTY)
        missing(AppointmentTags.NO_MATCHES)
    }

    @Test
    fun noMatchesOffersClearSearch() {
        list(AppointmentListUiState.Open(query = "nothing", content = Load.Ready(content())))
        click(AppointmentTags.CLEAR_SEARCH)
        assertEquals(listOf<AppointmentListEvent>(AppointmentListEvent.ClearSearch), listEvents)
    }

    @Test
    fun aFailedListRetriesAndLoadingShowsProgress() {
        list(AppointmentListUiState.Open(content = Load.Failed))
        click(RecordsTags.RETRY)
        assertEquals(listOf<AppointmentListEvent>(AppointmentListEvent.Retry), listEvents)
    }

    @Test
    fun aLoadingList() {
        list(AppointmentListUiState.Open())
        exists(RecordsTags.LOADING)
    }

    @Test
    fun aClosedListHasNoAddButton() {
        list(AppointmentListUiState.Closed)
        exists(AppointmentTags.CLOSED)
        missing(AppointmentTags.ADD)
    }

    // Detail

    private val detailEvents = mutableListOf<AppointmentDetailEvent>()
    private val nav = mutableListOf<String>()

    private fun detail(state: AppointmentDetailUiState) = show {
        AppointmentDetailScreen(
            state,
            { detailEvents += it },
            AppointmentDetailNavigation({ nav += "edit" }, { nav += "visit" }, { nav += "record:$it" }, { nav += "back" }),
        )
    }

    private fun shown(
        appointment: com.pirlruc.medsilo.domain.appointment.Appointment = AppointmentSamples.upcoming,
        recordId: String? = null,
        past: Boolean = false,
        otherZone: Boolean = false,
    ) = AppointmentDetailUiState.Shown(AppointmentView(appointment, recordId, past, otherZone))

    @Test
    fun theDetailShowsTheFactsAndEveryActionEmitsItsEvent() {
        detail(shown())
        compose.onNodeWithText("Synthetic check-up").assertExists()
        compose.onNodeWithText("Bring the synthetic test results.").assertExists()
        compose.onNodeWithText("30 min").assertExists()
        exists(AppointmentTags.CALENDAR)
        missing(AppointmentTags.RECORD_VISIT)
        missing(AppointmentTags.ZONE_LABEL)
        press(AppointmentTags.EDIT_OPEN)
        click(AppointmentTags.CANCEL)
        click(AppointmentTags.DELETE)
        assertEquals(listOf("edit"), nav)
        assertEquals(listOf(AppointmentDetailEvent.AskCancel, AppointmentDetailEvent.AskDelete), detailEvents)
    }

    @Test
    fun aPastAppointmentOffersRecordThisVisitAndALinkedOneOpensItsRecord() {
        detail(shown(past = true))
        click(AppointmentTags.RECORD_VISIT)
        assertEquals(listOf("visit"), nav)
    }

    @Test
    fun aLinkedAppointmentOpensItsRecord() {
        detail(shown(AppointmentSamples.past, recordId = "r1", past = true))
        missing(AppointmentTags.RECORD_VISIT)
        click(AppointmentTags.OPEN_RECORD)
        assertEquals(listOf("record:r1"), nav)
    }

    @Test
    fun aCancelledAllDayAppointmentInAnotherZone() {
        detail(shown(AppointmentSamples.cancelled.copy(time = AppointmentSamples.allDay.time), otherZone = true))
        exists(AppointmentTags.CANCELLED)
        exists(AppointmentTags.ZONE_LABEL)
        missing(AppointmentTags.CANCEL)
        compose.onNodeWithText("30 min").assertDoesNotExist()
    }

    @Test
    fun theCancelConfirmationConfirmsOrKeeps() {
        detail(shown().copy(confirm = DetailConfirm.CANCEL))
        compose.onNodeWithTag(AppointmentTags.CONFIRM_YES).performClick()
        compose.onNodeWithTag(AppointmentTags.CONFIRM_NO).performClick()
        assertEquals(listOf(AppointmentDetailEvent.ConfirmCancel, AppointmentDetailEvent.DismissConfirm), detailEvents)
    }

    @Test
    fun theDeleteConfirmationConfirms() {
        detail(shown().copy(confirm = DetailConfirm.DELETE))
        compose.onNodeWithText("Delete this appointment?").assertExists()
        compose.onNodeWithTag(AppointmentTags.CONFIRM_YES).performClick()
        assertEquals(listOf<AppointmentDetailEvent>(AppointmentDetailEvent.ConfirmDelete), detailEvents)
    }

    @Test
    fun aBusyDetailShowsProgressAndAMessageCanBeDismissed() {
        detail(shown().copy(busy = true, message = AppointmentMessage.NOT_DONE))
        exists(AppointmentTags.BUSY)
        missing(AppointmentTags.DELETE)
        compose.onNodeWithTag(AppointmentTags.EDIT_OPEN).assertIsNotEnabled()
        click(AppointmentTags.MESSAGE_DISMISS)
        assertEquals(listOf<AppointmentDetailEvent>(AppointmentDetailEvent.DismissMessage), detailEvents)
    }

    @Test
    fun aMissingDetail() {
        detail(AppointmentDetailUiState.Missing)
        exists(AppointmentTags.MISSING)
        missing(AppointmentTags.EDIT_OPEN)
    }

    @Test
    fun aClosedDetail() {
        detail(AppointmentDetailUiState.Closed)
        exists(AppointmentTags.CLOSED)
    }

    @Test
    fun aLoadingDetail() {
        detail(AppointmentDetailUiState.Deleted)
        exists(RecordsTags.LOADING)
    }

    @Test
    fun aFailedDetailRetries() {
        detail(AppointmentDetailUiState.Failed)
        click(RecordsTags.RETRY)
        assertEquals(listOf<AppointmentDetailEvent>(AppointmentDetailEvent.Retry), detailEvents)
    }

    // Edit

    private val editEvents = mutableListOf<AppointmentEditEvent>()

    private fun editing(form: AppointmentForm = AppointmentForms.of(AppointmentSamples.upcoming), deviceZone: String = zone.id) = AppointmentEditUiState.Editing(form, AppointmentForms.issues(form), AppointmentForms.note(form), deviceZone)

    private fun edit(state: AppointmentEditUiState, isNew: Boolean = false) = show {
        AppointmentEditScreen(state, isNew, { editEvents += it }) { nav += "back" }
    }

    @Test
    fun everyFieldEmitsItsEvent() {
        edit(editing())
        compose.onNodeWithTag(AppointmentTags.REASON).performTextInput("A")
        compose.onNodeWithTag(AppointmentTags.PROVIDER).performTextInput("B")
        compose.onNodeWithTag(AppointmentTags.PLACE).performTextInput("C")
        compose.onNodeWithTag(AppointmentTags.NOTES).performTextInput("D")
        compose.onNodeWithTag(AppointmentTags.DURATION).performTextInput("5")
        click(AppointmentTags.ALL_DAY)
        click(AppointmentTags.SAVE)
        missing(AppointmentTags.USE_DEVICE_ZONE)
        missing(AppointmentTags.REMINDER)
        missing(AppointmentTags.TIME_NOTE)
        // The fields are not fed back here, so each also reports its old text after the typed one; the first of each counts.
        assertEquals(
            listOf(
                AppointmentEditEvent.SetReason("ASynthetic check-up"),
                AppointmentEditEvent.SetProvider("BDr. Example"),
                AppointmentEditEvent.SetPlace("CExample Clinic"),
                AppointmentEditEvent.SetNotes("DBring the synthetic test results."),
                AppointmentEditEvent.SetDuration("530"),
                AppointmentEditEvent.SetAllDay(true),
                AppointmentEditEvent.Save,
            ),
            editEvents.distinctBy { it::class },
        )
    }

    @Test
    fun theDatePickerSetsTheDate() {
        edit(editing())
        click(AppointmentTags.DATE)
        compose.onNodeWithTag(RecordsTags.DATE_OK).performClick()
        compose.waitForIdle()
        assertEquals(listOf<AppointmentEditEvent>(AppointmentEditEvent.SetDate(AppointmentSamples.upcoming.time.date.toEpochDay())), editEvents)
        missing(RecordsTags.DATE_DIALOG)
    }

    @Test
    fun theTimePickerSetsTheTimeOrCancels() {
        edit(editing())
        click(AppointmentTags.TIME)
        compose.onNodeWithTag(AppointmentTags.TIME_OK).performClick()
        compose.waitForIdle()
        click(AppointmentTags.TIME)
        compose.onNodeWithTag(AppointmentTags.TIME_CANCEL).performClick()
        compose.waitForIdle()
        assertEquals(listOf<AppointmentEditEvent>(AppointmentEditEvent.SetTime(600)), editEvents)
        missing(AppointmentTags.TIME_DIALOG)
    }

    @Test
    fun anotherZoneOffersThePhoneZoneAndDirectModeShowsTheReminder() {
        edit(editing(AppointmentForms.of(AppointmentSamples.otherZone)).copy(directMode = true))
        click(AppointmentTags.USE_DEVICE_ZONE)
        click(AppointmentTags.reminder(ReminderChoice.ONE_DAY))
        assertEquals(listOf(AppointmentEditEvent.UseZone(zone.id), AppointmentEditEvent.SetReminder(ReminderChoice.ONE_DAY)), editEvents)
    }

    @Test
    fun aGapNoteAndIssuesAreShown() {
        val form = AppointmentForms.blank(AppointmentSamples.TODAY, zone)
            .copy(dateEpochDay = java.time.LocalDate.of(2027, 3, 28).toEpochDay(), minuteOfDay = 90, duration = "1", showIssues = true)
        edit(editing(form), isNew = true)
        compose.onNodeWithText("New appointment").assertExists()
        compose.onNodeWithTag(AppointmentTags.TIME_NOTE).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("This time does not exist on this date in Europe/Lisbon because the clocks go forward an hour.", substring = true)
            .assertExists()
        exists(AppointmentTags.ISSUES)
    }

    @Test
    fun anOverlapNoteIsShown() {
        val form = AppointmentForms.blank(AppointmentSamples.TODAY, zone).copy(dateEpochDay = java.time.LocalDate.of(2027, 10, 31).toEpochDay(), minuteOfDay = 90)
        edit(editing(form))
        compose.onNodeWithText("This time happens twice on this date in Europe/Lisbon because the clocks go back an hour. The first one is used.").assertExists()
    }

    @Test
    fun changedElsewhereOffersReloadAndOtherMessagesOnlyDismiss() {
        edit(editing().copy(message = AppointmentMessage.CHANGED))
        click(AppointmentTags.RELOAD)
        click(AppointmentTags.MESSAGE_DISMISS)
        assertEquals(listOf(AppointmentEditEvent.Reload, AppointmentEditEvent.DismissMessage), editEvents)
    }

    @Test
    fun aMessageWithoutReload() {
        edit(editing().copy(message = AppointmentMessage.LOCKED))
        exists(AppointmentTags.MESSAGE)
        missing(AppointmentTags.RELOAD)
    }

    @Test
    fun aBusyFormShowsProgressAndBackLeaves() {
        edit(editing().copy(busy = true))
        exists(AppointmentTags.SAVING)
        missing(AppointmentTags.SAVE)
        press(RecordsTags.BACK)
        assertEquals(listOf("back"), nav)
    }

    @Test
    fun aMissingForm() {
        edit(AppointmentEditUiState.Missing)
        exists(AppointmentTags.MISSING)
    }

    @Test
    fun aClosedForm() {
        edit(AppointmentEditUiState.Closed)
        exists(AppointmentTags.CLOSED)
    }

    @Test
    fun aLoadingForm() {
        edit(AppointmentEditUiState.Saved("x", true))
        exists(RecordsTags.LOADING)
    }
}
