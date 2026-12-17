package com.pirlruc.medsilo.ui.appointments

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.pirlruc.medsilo.domain.appointment.AppointmentBuckets
import com.pirlruc.medsilo.domain.appointment.CalendarBadge
import com.pirlruc.medsilo.domain.appointment.CalendarSection
import com.pirlruc.medsilo.domain.appointment.CalendarSection.Kind
import com.pirlruc.medsilo.domain.appointment.EventLabels
import com.pirlruc.medsilo.domain.appointment.Notices
import com.pirlruc.medsilo.domain.appointment.PermissionAsk
import com.pirlruc.medsilo.ui.records.Load
import com.pirlruc.medsilo.ui.records.RecordDetailScreen
import com.pirlruc.medsilo.ui.records.RecordDetailUiState
import com.pirlruc.medsilo.ui.records.RecordSamples
import com.pirlruc.medsilo.ui.records.VisitLink
import com.pirlruc.medsilo.ui.theme.MedsiloTheme
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Every calendar control of the appointment screens emits its event; every calendar state shows its tag. Synthetic data only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "w411dp-h2400dp")
class AppointmentCalendarScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private val labels = EventLabels("Appointment", "With:")

    private val shown = mutableStateOf<(@Composable () -> Unit)?>(null)
    private var started = false

    /** Shows [content]; a later call swaps it in the same composition, since a rule sets its content once. */
    private fun show(content: @Composable () -> Unit) {
        shown.value = content
        if (!started) {
            started = true
            compose.setContent { MedsiloTheme { shown.value?.invoke() } }
        }
        compose.waitForIdle()
    }

    private fun click(tag: String) {
        compose.onNodeWithTag(tag).performScrollTo().performClick()
        compose.waitForIdle()
    }

    /** A click on a node outside a scrolling column: the top bar or a dialog. */
    private fun press(tag: String) {
        compose.onNodeWithTag(tag).performClick()
        compose.waitForIdle()
    }

    private fun exists(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true).assertExists()

    private fun missing(tag: String) = assertTrue(compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isEmpty())

    // Detail

    private val detailEvents = mutableListOf<AppointmentDetailEvent>()
    private var settingsOpened = 0

    private fun detail(panel: CalendarPanel, confirm: DetailConfirm? = null, removeOnCancel: Boolean = true) = show {
        val view = AppointmentView(AppointmentSamples.upcoming, null, false, false)
        AppointmentDetailScreen(
            AppointmentDetailUiState.Shown(view, confirm, calendar = panel, removeOnCancel = removeOnCancel),
            { detailEvents += it },
            AppointmentDetailNavigation({}, {}, {}, {}, calendarSettings = { settingsOpened++ }),
        )
    }

    @Test
    fun aLinkedEventWithEveryNoticeOffersUpdateRemoveAndShareAndOpensTheSettings() {
        val notices = Notices.CHANGED_IN_CALENDAR or Notices.ZONE_RULES_CHANGED or Notices.EXTRA_COPY
        detail(CalendarPanel(CalendarSection(Kind.LINKED, notices = notices, updateWaiting = true), true, note = CalendarNote(CalendarNote.Kind.BUSY)))
        listOf(
            AppointmentTags.CAL_NOTICE_CHANGED,
            AppointmentTags.CAL_NOTICE_ZONE,
            AppointmentTags.CAL_NOTICE_COPY,
            AppointmentTags.CAL_NOT_UPDATED,
            AppointmentTags.CAL_NOTE,
        ).forEach(::exists)
        click(AppointmentTags.CAL_UPDATE)
        click(AppointmentTags.CAL_REMOVE)
        click(AppointmentTags.CAL_SHARE)
        click(AppointmentTags.CAL_NOTE_DISMISS)
        click(AppointmentTags.CAL_SETTINGS)
        assertEquals(
            listOf(
                CalendarPanelEvent.Ask(CalendarWork.UPDATE),
                CalendarPanelEvent.Ask(CalendarWork.REMOVE),
                CalendarPanelEvent.Ask(CalendarWork.SHARE),
                CalendarPanelEvent.DismissNote,
            ),
            detailEvents,
        )
        assertEquals(1, settingsOpened)
        missing(AppointmentTags.CAL_ADD)
    }

    @Test
    fun eachStateOffersItsMainAction() {
        detail(CalendarPanel(CalendarSection(Kind.CONFIRM_TEXT), true))
        click(AppointmentTags.CAL_CHECK_TEXT)
        detail(CalendarPanel(CalendarSection(Kind.NOT_ADDED), true))
        click(AppointmentTags.CAL_ADD)
        detail(CalendarPanel(CalendarSection(Kind.GONE)))
        click(AppointmentTags.CAL_OPEN_APP)
        assertEquals(
            listOf(CalendarWork.CONFIRM_PENDING, CalendarWork.ADD, CalendarWork.HAND_OFF).map { CalendarPanelEvent.Ask(it) },
            detailEvents,
        )
    }

    @Test
    fun whileWorkingNoActionShowsAndANoteWithACountReadsIt() {
        detail(CalendarPanel(CalendarSection(Kind.NOT_ADDED), true, working = CalendarWork.ADD, note = CalendarNote(CalendarNote.Kind.COPIES_LEFT, 3)))
        exists(AppointmentTags.CAL_WORKING)
        missing(AppointmentTags.CAL_ADD)
        compose.onNodeWithText("3 other copies were left in your calendar.").assertExists()
    }

    @Test
    fun theWarningContinuesOrCancels() {
        val warning = CalendarWarnings.of(CalendarWork.HAND_OFF, AppointmentSamples.upcoming, labels, CalendarSettingView(), true)
        detail(CalendarPanel(CalendarSection(Kind.NOT_ADDED), warning = warning))
        exists(AppointmentTags.CAL_WARNING_PREVIEW)
        exists(AppointmentTags.CAL_WARNING_DESTINATION)
        press(AppointmentTags.CAL_WARNING_CONTINUE)
        press(AppointmentTags.CAL_WARNING_CANCEL)
        assertEquals(listOf(CalendarPanelEvent.Continue, CalendarPanelEvent.CancelWarning), detailEvents)
    }

    @Test
    fun deleteAnywayConfirmsOrKeeps() {
        detail(CalendarPanel(), DetailConfirm.DELETE_ANYWAY)
        press(AppointmentTags.CONFIRM_YES)
        press(AppointmentTags.CONFIRM_NO)
        assertEquals(listOf(AppointmentDetailEvent.ConfirmDeleteAnyway, AppointmentDetailEvent.DismissConfirm), detailEvents)
    }

    @Test
    fun cancellingAManagedEventOffersToRemoveIt() {
        detail(CalendarPanel(CalendarSection(Kind.LINKED), true), DetailConfirm.CANCEL, removeOnCancel = false)
        press(AppointmentTags.CAL_CANCEL_REMOVE)
        assertEquals(listOf<AppointmentDetailEvent>(AppointmentDetailEvent.ToggleRemoveOnCancel), detailEvents)
    }

    @Test
    fun cancellingAHandedOffEventSaysMedSiloCannotRemoveIt() {
        detail(CalendarPanel(CalendarSection(Kind.OPENED_IN_CALENDAR_APP, openedAtMs = 0)), DetailConfirm.CANCEL)
        missing(AppointmentTags.CAL_CANCEL_REMOVE)
        compose.onNodeWithText("The event stays in your calendar app. Remove it there.").assertExists()
    }

    // Edit

    private val editEvents = mutableListOf<AppointmentEditEvent>()

    private fun edit(state: AppointmentEditUiState) = show { AppointmentEditScreen(state, false, { editEvents += it }, {}) }

    @Test
    fun everyOptInAndTheOwnTitleEmitTheirEvents() {
        val form = AppointmentForms.of(AppointmentSamples.upcoming)
        edit(AppointmentEditUiState.Editing(form, emptySet(), null, AppointmentSamples.LISBON.id))
        ShareField.entries.forEach { click(AppointmentTags.share(it)) }
        compose.onNodeWithTag(AppointmentTags.SHARE_OWN_TITLE).performScrollTo().performTextInput("Own")
        exists(AppointmentTags.SHARE_PREVIEW)
        assertEquals(
            ShareField.entries.map { AppointmentEditEvent.SetShare(it, true) } + AppointmentEditEvent.SetOwnTitle("Own"),
            editEvents,
        )
    }

    @Test
    fun theTextCheckContinuesOrCancelsAndWaitsWhileBusy() {
        val warning = CalendarWarnings.of(CalendarWork.UPDATE, AppointmentSamples.upcoming, labels, CalendarSettingView(), false)
        edit(AppointmentEditUiState.CalendarCheck(AppointmentSamples.UPCOMING_ID, warning))
        press(AppointmentTags.CAL_WARNING_CONTINUE)
        press(AppointmentTags.CAL_WARNING_CANCEL)
        assertEquals(listOf(AppointmentEditEvent.CalendarContinue, AppointmentEditEvent.CalendarCancel), editEvents)
        edit(AppointmentEditUiState.CalendarCheck(AppointmentSamples.UPCOMING_ID, warning, busy = true))
        missing(AppointmentTags.CAL_WARNING)
    }

    // List and record

    @Test
    fun theListOpensTheCalendarSettings() {
        var opened = 0
        show {
            AppointmentListScreen(
                AppointmentListUiState.Open(content = Load.Ready(AppointmentListContent(AppointmentBuckets.split(emptyList(), AppointmentSamples.NOW, AppointmentSamples.LISBON), emptySet(), AppointmentSamples.LISBON))),
                {},
                AppointmentListNavigation({}, {}, {}, settings = { opened++ }),
            )
        }
        press(AppointmentTags.CALENDAR_SETTINGS_OPEN)
        assertEquals(1, opened)
    }

    @Test
    fun eachRowShowsItsCalendarBadgeWithAnIdOnlyTag() {
        val zone = AppointmentSamples.LISBON
        val content = AppointmentListContent(
            AppointmentBuckets.split(listOf(AppointmentSamples.upcoming, AppointmentSamples.cancelled), AppointmentSamples.NOW, zone),
            emptySet(),
            zone,
            mapOf(AppointmentSamples.UPCOMING_ID to CalendarBadge.CHANGED_IN_CALENDAR, AppointmentSamples.CANCELLED_ID to CalendarBadge.GONE),
        )
        show { AppointmentListScreen(AppointmentListUiState.Open(content = Load.Ready(content)), {}, AppointmentListNavigation({}, {}, {})) }
        exists(AppointmentTags.badge(AppointmentSamples.UPCOMING_ID, ListBadge.CHANGED_IN_CALENDAR))
        exists(AppointmentTags.badge(AppointmentSamples.CANCELLED_ID, ListBadge.CANCELLED))
        exists(AppointmentTags.badge(AppointmentSamples.CANCELLED_ID, ListBadge.GONE_FROM_CALENDAR))
        compose.onNodeWithText("Changed in calendar").assertExists()
        compose.onNodeWithText("Removed from calendar").assertExists()
        missing(AppointmentTags.badge(AppointmentSamples.UPCOMING_ID, ListBadge.IN_CALENDAR))
    }

    @Test
    fun aVisitRecordLeadsBackToItsAppointment() {
        var opened = 0
        val record = RecordSamples.record()
        show {
            RecordDetailScreen(RecordDetailUiState(record = Load.Ready(record)), {}, {}, {}, {}, {}, {}, {}, visit = VisitLink(LocalDate.of(2026, 12, 9)) { opened++ })
        }
        compose.onNodeWithText("From the appointment of", substring = true).assertExists()
        press(AppointmentTags.RECORD_FROM)
        assertEquals(1, opened)
    }

    // Settings

    private val settingsEvents = mutableListOf<CalendarSettingsEvent>()
    private val chosen = CalendarSettingView(true, 7, "Synthetic", "synthetic@example.invalid", false, "fp-synthetic")
    private val off = CalendarSettingsUiState.Shown(CalendarSettingView(), PermissionAsk.ASK, 36)
    private val listed = CalendarSettingsUiState.Shown(
        chosen,
        PermissionAsk.ON,
        36,
        available = true,
        calendars = listOf(FakeAppointmentCalendar.SYNTHETIC, FakeAppointmentCalendar.LOCAL),
    )

    private fun settings(state: CalendarSettingsUiState) = show { CalendarSettingsScreen(state, { settingsEvents += it }, {}) }

    @Test
    fun theSwitchPickerAndRemoveAllEmitTheirEvents() {
        settings(listed)
        click(AppointmentTags.SETTINGS_SWITCH)
        click(AppointmentTags.calendar(9))
        click(AppointmentTags.SETTINGS_REMOVE_ALL)
        assertEquals(
            listOf(CalendarSettingsEvent.Toggle(false), CalendarSettingsEvent.Pick(9), CalendarSettingsEvent.AskRemoveAll),
            settingsEvents,
        )
    }

    @Test
    fun theSwitchIsQuietWhileBusy() {
        settings(off.copy(busy = SettingsBusy.ASKING))
        exists(AppointmentTags.SETTINGS_ASKING)
        click(AppointmentTags.SETTINGS_SWITCH)
        assertTrue(settingsEvents.isEmpty())
    }

    @Test
    fun accessThatIsOffOrBlockedLeadsToItsAnswer() {
        settings(off.copy(setting = chosen))
        click(AppointmentTags.SETTINGS_ALLOW)
        settings(off.copy(access = PermissionAsk.BLOCKED))
        click(AppointmentTags.SETTINGS_OPEN)
        assertEquals(listOf(CalendarSettingsEvent.Toggle(true), CalendarSettingsEvent.OpenSettings), settingsEvents)
    }

    @Test
    fun eachPickerStateShowsItsLine() {
        settings(listed.copy(available = false))
        exists(AppointmentTags.SETTINGS_NO_STORAGE)
        settings(listed.copy(calendars = emptyList()))
        exists(AppointmentTags.SETTINGS_NONE)
        missing(AppointmentTags.SETTINGS_SHARED_HINT)
        settings(listed)
        exists(AppointmentTags.SETTINGS_SHARED_HINT)
        settings(listed.copy(calendars = listOf(FakeAppointmentCalendar.LOCAL), failed = true))
        exists(AppointmentTags.SETTINGS_MISSING)
        exists(AppointmentTags.SETTINGS_FAILED)
        settings(off.copy(busy = SettingsBusy.REMOVING))
        exists(AppointmentTags.SETTINGS_REMOVING)
        missing(AppointmentTags.SETTINGS_REMOVE_ALL)
    }

    @Test
    fun theReportIsDismissed() {
        settings(off.copy(report = RemoveAllReport(1, 1, 0, 0)))
        exists(AppointmentTags.SETTINGS_REPORT)
        compose.onNodeWithText("Dismiss").performScrollTo().performClick()
        assertEquals(listOf<CalendarSettingsEvent>(CalendarSettingsEvent.DismissReport), settingsEvents)
    }

    @Test
    fun theReportNamesUpdatesOffAsTheCause() {
        settings(off.copy(report = RemoveAllReport(0, 0, 0, 0, updatesOff = 2)))
        compose.onNodeWithText("2 calendar events were left because calendar updates are off for this person. Turn them on to remove them.")
            .performScrollTo().assertExists()
    }

    @Test
    fun theDialogsConfirmOrDismiss() {
        settings(off.copy(dialog = SettingsDialog.REMOVE_ALL))
        press(AppointmentTags.CONFIRM_YES)
        press(AppointmentTags.CONFIRM_NO)
        settings(off.copy(dialog = SettingsDialog.TURNED_OFF))
        press(AppointmentTags.CONFIRM_YES)
        settings(off.copy(sdk = 30, dialog = SettingsDialog.TURNED_OFF))
        press(AppointmentTags.CONFIRM_YES)
        assertEquals(
            listOf(
                CalendarSettingsEvent.ConfirmRemoveAll,
                CalendarSettingsEvent.DismissDialog,
                CalendarSettingsEvent.Revoke,
                CalendarSettingsEvent.OpenSettings,
            ),
            settingsEvents,
        )
    }

    /** 24 calendars of one account, given in reverse, and first the wanted one, whose name sorts last (25 in all). */
    private val wanted = CalendarChoice(200, "Zulu synthetic", "synthetic@example.invalid", false, "fp-wanted")
    private val many = listOf(wanted) +
        (24 downTo 1).map { CalendarChoice(100L + it, "Synthetic %02d".format(it), "synthetic@example.invalid", false, "fp-$it") }
    private val longList = listed.copy(setting = CalendarSettingView(directEnabled = true), calendars = many)

    private fun top(id: Long) = compose.onNodeWithTag(AppointmentTags.calendar(id)).fetchSemanticsNode().positionInRoot.y

    /** A picker that keeps what was picked, as the view model does once the write is done. */
    private fun pickingSettings(start: CalendarSettingsUiState.Shown) {
        val state = mutableStateOf(start)
        show {
            CalendarSettingsScreen(state.value, { event ->
                settingsEvents += event
                if (event is CalendarSettingsEvent.Pick) {
                    val picked = many.first { it.id == event.calendarId }
                    state.value = state.value.copy(setting = CalendarSettingView(true, picked.id, picked.displayName, picked.accountName, false, picked.fingerprint))
                }
            }, {})
        }
    }

    @Test
    @Config(qualifiers = "w411dp-h800dp")
    fun aLongListIsSortedByNameAndItsLastCalendarCanBeScrolledToAndPicked() {
        pickingSettings(longList)
        val shown = (101L..124L) + 200L
        assertEquals(shown, shown.sortedBy { top(it) })
        compose.onNodeWithTag(AppointmentTags.calendar(200)).assertIsNotDisplayed()
        click(AppointmentTags.calendar(200))
        compose.onNodeWithTag(AppointmentTags.calendar(200)).assertIsDisplayed().assertIsSelected()
        compose.onNodeWithTag(AppointmentTags.calendar(124)).assertIsNotSelected()
        assertEquals(listOf<CalendarSettingsEvent>(CalendarSettingsEvent.Pick(200)), settingsEvents)
    }

    @Test
    @Config(qualifiers = "w411dp-h800dp")
    fun aChosenCalendarFarDownTheListIsScrolledIntoViewWhenTheListShows() {
        pickingSettings(longList.copy(calendars = null))
        compose.onNodeWithTag(AppointmentTags.calendar(200)).assertDoesNotExist()
        pickingSettings(longList.copy(setting = CalendarSettingView(true, 200, wanted.displayName, wanted.accountName, false, wanted.fingerprint)))
        compose.onNodeWithTag(AppointmentTags.calendar(200)).assertIsDisplayed().assertIsSelected()
        compose.onNodeWithTag(AppointmentTags.calendar(101)).assertIsNotDisplayed()
    }

    @Test
    fun loadingAndClosedShowTheirStates() {
        settings(CalendarSettingsUiState.Closed)
        exists(AppointmentTags.CLOSED)
        settings(CalendarSettingsUiState.Loading)
        missing(AppointmentTags.SETTINGS_SWITCH)
    }
}
