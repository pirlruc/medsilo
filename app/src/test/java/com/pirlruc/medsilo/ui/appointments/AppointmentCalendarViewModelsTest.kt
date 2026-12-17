package com.pirlruc.medsilo.ui.appointments

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import com.pirlruc.medsilo.data.AppointmentSaveResult
import com.pirlruc.medsilo.domain.appointment.CalendarBadge
import com.pirlruc.medsilo.domain.appointment.CalendarSection
import com.pirlruc.medsilo.domain.appointment.CalendarSection.Kind
import com.pirlruc.medsilo.domain.appointment.DirectGate
import com.pirlruc.medsilo.domain.appointment.EventShare
import com.pirlruc.medsilo.domain.appointment.EventText
import com.pirlruc.medsilo.domain.appointment.ReminderChoice
import com.pirlruc.medsilo.domain.export.ExportDestination
import com.pirlruc.medsilo.domain.export.WarningParagraph
import com.pirlruc.medsilo.ui.records.createdIn
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The calendar parts of the detail and edit view models on fakes: every warning, launch, write and note. Synthetic data only. */
@OptIn(ExperimentalCoroutinesApi::class)
class AppointmentCalendarViewModelsTest {
    private val data = FakeAppointmentsData()
    private val calendar = data.calendar
    private val clock = FakeAppointmentClock()
    private val stores = mutableListOf<ViewModelStore>()

    private inline fun <reified T : ViewModel> make(crossinline create: () -> T): T = createdIn(ViewModelStore().also { stores += it }, create)

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        data.appointments.value = listOf(AppointmentSamples.upcoming, AppointmentSamples.past, AppointmentSamples.cancelled)
        calendar.setting.value = CalendarSettingView(true, 7, "Synthetic", "synthetic@example.invalid", false, "fp-synthetic")
    }

    @After
    fun tearDown() {
        stores.forEach(ViewModelStore::clear)
        Dispatchers.resetMain()
    }

    private fun detail(id: String = AppointmentSamples.UPCOMING_ID) = make { AppointmentDetailViewModel(id, data, clock) }

    private fun AppointmentDetailViewModel.shown() = state.value as AppointmentDetailUiState.Shown

    private fun AppointmentDetailViewModel.panel() = shown().calendar

    private val hash = EventText.of(AppointmentSamples.upcoming, calendar.labels).hash()

    // Detail: reading

    @Test
    fun theDetailReconcilesOnceAndShowsTheSectionDirectModeAndSetting() {
        data.directMode.value = true
        calendar.section.value = CalendarSection(Kind.LINKED, notices = 4)
        val model = detail()
        assertEquals(listOf("reconcile"), calendar.calls)
        assertEquals(CalendarSection(Kind.LINKED, notices = 4), model.panel().section)
        assertTrue(model.panel().directMode)
        assertTrue(model.panel().managed)
        assertEquals("Synthetic", model.panel().setting.displayName)
        calendar.section.value = CalendarSection(Kind.OPENED_IN_CALENDAR_APP, openedAtMs = 5)
        assertTrue(model.panel().handedOff)
        assertFalse(model.panel().managed)
    }

    @Test
    fun aCalendarReadThatFailsShowsNotAddedAndTheRestStillLoads() {
        calendar.failSection = IOException("synthetic")
        val model = detail()
        assertEquals(Kind.NOT_ADDED, model.panel().section?.kind)
        assertEquals(AppointmentSamples.UPCOMING_ID, model.shown().view.appointment.id)
    }

    // Detail: warnings and writes

    @Test
    fun addShowsTheDirectWarningAndPassesTheHashOfTheTextShown() {
        val model = detail()
        model.onEvent(CalendarPanelEvent.Ask(CalendarWork.ADD))
        val warning = model.panel().warning!!
        assertEquals(ExportDestination.CALENDAR_DIRECT, warning.warning.destination)
        assertEquals(listOf("Appointment"), warning.warning.preview)
        assertEquals("Synthetic (synthetic@example.invalid)", warning.warning.calendarName)
        assertEquals(listOf(WarningParagraph.CALENDAR_VISIBLE, WarningParagraph.CREATED_BY_MEDSILO), warning.warning.paragraphs)
        model.onEvent(CalendarPanelEvent.Ask(CalendarWork.SHARE))
        assertEquals(CalendarWork.ADD, model.panel().warning?.work)
        model.onEvent(CalendarPanelEvent.Continue)
        assertEquals(listOf("reconcile", "add"), calendar.calls)
        assertEquals(listOf(hash), calendar.hashes)
        assertNull(model.panel().working)
        assertNull(model.panel().note)
        model.onEvent(CalendarPanelEvent.Continue)
        assertEquals(1, calendar.calls.count { it == "add" })
    }

    @Test
    fun aReminderAddsTheLockScreenLineAndAnOptInAddsItsText() {
        val shared = AppointmentSamples.upcoming.copy(reminder = ReminderChoice.ONE_HOUR, share = EventShare(place = true, ownTitle = "Check"))
        data.appointments.value = listOf(shared)
        val model = detail()
        model.onEvent(CalendarPanelEvent.Ask(CalendarWork.ADD))
        val warning = model.panel().warning!!
        assertEquals(listOf("Check", "Example Clinic"), warning.warning.preview)
        assertTrue(WarningParagraph.REMINDER_LOCK_SCREEN in warning.warning.paragraphs)
        assertFalse(warning.text.description.orEmpty().contains("Synthetic"))
    }

    @Test
    fun theHandOffLaunchesAndIsRecordedOnlyWhenAnAppTookIt() {
        calendar.section.value = CalendarSection(Kind.OPENED_IN_CALENDAR_APP, openedAtMs = 1)
        val model = detail()
        model.onEvent(CalendarPanelEvent.Ask(CalendarWork.HAND_OFF))
        val warning = model.panel().warning!!
        assertEquals(ExportDestination.CALENDAR_HANDOFF, warning.warning.destination)
        assertNull(warning.warning.calendarName)
        assertTrue(warning.secondEvent)
        model.onEvent(CalendarPanelEvent.Continue)
        val launch = model.panel().launch as CalendarLaunch.HandOff
        assertEquals(AppointmentSamples.upcoming, launch.appointment)
        assertEquals(CalendarWork.HAND_OFF, model.panel().working)
        model.onEvent(CalendarPanelEvent.Launched(true))
        assertEquals(listOf("reconcile", "handedOff"), calendar.calls)
        assertEquals(listOf(hash), calendar.hashes)
        assertNull(model.panel().working)

        model.onEvent(CalendarPanelEvent.Ask(CalendarWork.HAND_OFF))
        model.onEvent(CalendarPanelEvent.Continue)
        model.onEvent(CalendarPanelEvent.Launched(false))
        assertEquals(CalendarNote(CalendarNote.Kind.NO_CALENDAR_APP), model.panel().note)
        assertEquals(1, calendar.calls.count { it == "handedOff" })
        model.onEvent(CalendarPanelEvent.Launched(true))
        assertEquals(1, calendar.calls.count { it == "handedOff" })
        model.onEvent(CalendarPanelEvent.DismissNote)
        assertNull(model.panel().note)
    }

    @Test
    fun aDirectAddAfterAHandOffWarnsOfASecondEventAndAFirstAddDoesNot() {
        data.directMode.value = true
        calendar.section.value = CalendarSection(Kind.OPENED_IN_CALENDAR_APP, openedAtMs = 1)
        val model = detail()
        model.onEvent(CalendarPanelEvent.Ask(CalendarWork.ADD))
        val warning = model.panel().warning!!
        assertEquals(ExportDestination.CALENDAR_DIRECT, warning.warning.destination)
        assertTrue(warning.secondEvent)
        model.onEvent(CalendarPanelEvent.CancelWarning)
        calendar.section.value = CalendarSection(Kind.NOT_ADDED)
        model.onEvent(CalendarPanelEvent.Ask(CalendarWork.ADD))
        assertFalse(model.panel().warning!!.secondEvent)
    }

    @Test
    fun cancellingAnUpdateSaysCalendarNotUpdatedAndContinuingPushes() {
        val model = detail()
        model.onEvent(CalendarPanelEvent.Ask(CalendarWork.UPDATE))
        model.onEvent(CalendarPanelEvent.CancelWarning)
        assertEquals(CalendarNote(CalendarNote.Kind.NOT_UPDATED), model.panel().note)
        assertEquals(listOf("reconcile"), calendar.calls)
        model.onEvent(CalendarPanelEvent.Ask(CalendarWork.UPDATE))
        model.onEvent(CalendarPanelEvent.Continue)
        assertEquals(listOf("reconcile", "update"), calendar.calls)

        calendar.section.value = CalendarSection(Kind.LINKED, updateWaiting = true)
        model.onEvent(CalendarPanelEvent.DismissNote)
        model.onEvent(CalendarPanelEvent.Ask(CalendarWork.UPDATE))
        model.onEvent(CalendarPanelEvent.CancelWarning)
        assertNull(model.panel().note)
        model.onEvent(CalendarPanelEvent.Ask(CalendarWork.SHARE))
        model.onEvent(CalendarPanelEvent.CancelWarning)
        assertNull(model.panel().note)
    }

    @Test
    fun aPendingTextIsConfirmedAndEveryOutcomeLeavesItsNote() {
        val model = detail()
        val cases = listOf(
            CalendarOutcome.Removed(2, 0) to CalendarNote(CalendarNote.Kind.COPIES_LEFT, 2),
            CalendarOutcome.Removed(0, 1) to CalendarNote(CalendarNote.Kind.REMOVAL_PENDING),
            CalendarOutcome.Removed(0, 0) to null,
            CalendarOutcome.NotReady(DirectGate.ACCESS_OFF) to CalendarNote(CalendarNote.Kind.ACCESS_OFF),
            CalendarOutcome.NotReady(DirectGate.NO_PROVIDER) to CalendarNote(CalendarNote.Kind.NO_STORAGE),
            CalendarOutcome.NotReady(DirectGate.CALENDAR_CHANGED) to CalendarNote(CalendarNote.Kind.CHOOSE_CALENDAR),
            CalendarOutcome.NotReady(DirectGate.DIRECT_OFF) to CalendarNote(CalendarNote.Kind.UPDATES_OFF),
            CalendarOutcome.NeedsConfirmation to CalendarNote(CalendarNote.Kind.TEXT_CHANGED),
            CalendarOutcome.Busy to CalendarNote(CalendarNote.Kind.BUSY),
            CalendarOutcome.Failed to CalendarNote(CalendarNote.Kind.FAILED),
            CalendarOutcome.NotFound to null,
            CalendarOutcome.Locked to null,
        )
        for ((outcome, note) in cases) {
            calendar.outcome = outcome
            model.onEvent(CalendarPanelEvent.Ask(CalendarWork.CONFIRM_PENDING))
            model.onEvent(CalendarPanelEvent.Continue)
            assertEquals("$outcome", note, model.panel().note)
        }
        assertEquals(cases.size, calendar.calls.count { it == "pending" })
        calendar.failWrite = IllegalStateException("synthetic lock")
        model.onEvent(CalendarPanelEvent.Ask(CalendarWork.REMOVE))
        assertEquals(CalendarNote(CalendarNote.Kind.FAILED), model.panel().note)
        assertEquals(CalendarNote.Kind.UPDATES_OFF, CalendarPanelReducer.gateNote(DirectGate.OPEN))
        assertEquals(CalendarNote.Kind.CHOOSE_CALENDAR, CalendarPanelReducer.gateNote(DirectGate.NO_CALENDAR))
    }

    @Test
    fun removeStartsWithoutAWarningAndAskingWhileWorkingDoesNothing() {
        val gate = CompletableDeferred<Unit>()
        calendar.gate = gate
        val model = detail()
        model.onEvent(CalendarPanelEvent.Ask(CalendarWork.REMOVE))
        assertEquals(CalendarWork.REMOVE, model.panel().working)
        assertNull(model.panel().warning)
        model.onEvent(CalendarPanelEvent.Ask(CalendarWork.ADD))
        assertNull(model.panel().warning)
        gate.complete(Unit)
        assertNull(model.panel().working)
        assertEquals(listOf("reconcile", "remove"), calendar.calls)
    }

    @Test
    fun anEventThatCameBackIsOpenedByIdAndTriedAgainWithoutAWarning() {
        calendar.section.value = CalendarSection(Kind.STILL_IN_CALENDAR, holdsEvent = true, eventId = 42, canRetry = true)
        val model = detail()
        model.onEvent(CalendarPanelEvent.Ask(CalendarWork.OPEN_EVENT))
        assertNull(model.panel().warning)
        assertEquals(CalendarLaunch.ViewEvent(42), model.panel().launch)
        assertEquals(CalendarWork.OPEN_EVENT, model.panel().working)
        model.onEvent(CalendarPanelEvent.Launched(false))
        assertEquals(CalendarNote(CalendarNote.Kind.DELETE_IN_CALENDAR_APP), model.panel().note)
        assertNull(model.panel().working)

        calendar.outcome = CalendarOutcome.Removed(0, 0, waiting = 1)
        model.onEvent(CalendarPanelEvent.Ask(CalendarWork.TRY_AGAIN))
        assertNull(model.panel().warning)
        assertEquals(listOf("reconcile", "tryAgain"), calendar.calls)
        assertEquals(CalendarNote(CalendarNote.Kind.WAITING_FOR_SYNC), model.panel().note)

        calendar.outcome = CalendarOutcome.Busy
        model.onEvent(CalendarPanelEvent.Ask(CalendarWork.TRY_AGAIN))
        assertEquals(CalendarNote(CalendarNote.Kind.REMOVE_FIRST), model.panel().note)
    }

    @Test
    fun openingAnEventWhoseIdIsUnknownDoesNothing() {
        calendar.section.value = CalendarSection(Kind.STILL_IN_CALENDAR, holdsEvent = true)
        val model = detail()
        model.onEvent(CalendarPanelEvent.Ask(CalendarWork.OPEN_EVENT))
        assertNull(model.panel().launch)
        assertNull(model.panel().working)
    }

    @Test
    fun addingAgainAnEventMedSiloCannotFindWarnsThatACopyMayExist() {
        data.directMode.value = true
        calendar.section.value = CalendarSection(Kind.GONE)
        val model = detail()
        model.onEvent(CalendarPanelEvent.Ask(CalendarWork.ADD))
        assertTrue(model.panel().warning!!.copyMayExist)
        model.onEvent(CalendarPanelEvent.CancelWarning)
        model.onEvent(CalendarPanelEvent.Ask(CalendarWork.SHARE))
        assertFalse(model.panel().warning!!.copyMayExist)
        model.onEvent(CalendarPanelEvent.CancelWarning)
        calendar.section.value = CalendarSection(Kind.NOT_ADDED)
        model.onEvent(CalendarPanelEvent.Ask(CalendarWork.ADD))
        assertFalse(model.panel().warning!!.copyMayExist)
    }

    @Test
    fun aFileThatCannotBeWrittenSaysSo() {
        val model = detail()
        model.onEvent(CalendarPanelEvent.Ask(CalendarWork.SHARE))
        assertEquals(ExportDestination.SHARE, model.panel().warning?.warning?.destination)
        assertEquals(listOf(WarningParagraph.SHARE_COPY), model.panel().warning?.warning?.paragraphs)
        model.onEvent(CalendarPanelEvent.Continue)
        assertEquals(listOf("reconcile", "export"), calendar.calls)
        assertEquals(CalendarNote(CalendarNote.Kind.EXPORT_FAILED), model.panel().note)
        assertNull(model.panel().launch)
    }

    @Test
    fun theShareFileIsAskedForWithTheHashOfTheTextShown() {
        val model = detail()
        model.onEvent(CalendarPanelEvent.Ask(CalendarWork.SHARE))
        val hash = model.panel().warning?.hash
        model.onEvent(CalendarPanelEvent.Continue)
        assertEquals(listOf(hash), calendar.shareHashes)
    }

    @Test
    fun aShareWhoseTextChangedAsksToTryAgainAndMakesNoLaunch() {
        calendar.shareTextChanged = true
        val model = detail()
        model.onEvent(CalendarPanelEvent.Ask(CalendarWork.SHARE))
        model.onEvent(CalendarPanelEvent.Continue)
        assertEquals(CalendarNote(CalendarNote.Kind.TEXT_CHANGED), model.panel().note)
        assertNull(model.panel().launch)
    }

    @Test
    fun calendarEventsBeforeTheAppointmentLoadsAreIgnored() {
        data.failRead = IOException("synthetic")
        val model = detail()
        model.onEvent(CalendarPanelEvent.Ask(CalendarWork.ADD))
        model.onEvent(CalendarPanelEvent.Continue)
        assertEquals(AppointmentDetailUiState.Failed, model.state.value)
        assertFalse("add" in calendar.calls)
    }

    // Detail: delete and cancel

    @Test
    fun aBlockedDeleteOffersDeleteAnywayWhichSkipsTheCalendar() {
        data.deleteResult = DeleteOutcome.CALENDAR_BLOCKED
        val model = detail()
        model.onEvent(AppointmentDetailEvent.AskDelete)
        model.onEvent(AppointmentDetailEvent.ConfirmDelete)
        assertEquals(DetailConfirm.DELETE_ANYWAY, model.shown().confirm)
        assertFalse(model.shown().busy)
        model.onEvent(AppointmentDetailEvent.ConfirmDeleteAnyway)
        assertEquals(listOf(AppointmentSamples.UPCOMING_ID), data.deletedAnyway)
        assertEquals(AppointmentDetailUiState.Deleted, model.state.value)
    }

    @Test
    fun aDeleteAnywayThatFailsOrIsNotDoneKeepsTheDetail() {
        data.deleteResult = DeleteOutcome.CALENDAR_BLOCKED
        data.deleteAnywayResult = DeleteOutcome.NOT_DONE
        val model = detail()
        model.onEvent(AppointmentDetailEvent.AskDelete)
        model.onEvent(AppointmentDetailEvent.ConfirmDelete)
        model.onEvent(AppointmentDetailEvent.ConfirmDeleteAnyway)
        assertEquals(AppointmentMessage.NOT_DONE, model.shown().message)
        model.onEvent(AppointmentDetailEvent.ConfirmDeleteAnyway)
        assertEquals(1, data.deletedAnyway.size)
    }

    @Test
    fun cancelRemovesTheEventWhenTheBoxStaysCheckedAndTheEventIsManaged() {
        calendar.section.value = CalendarSection(Kind.LINKED)
        val model = detail()
        assertTrue(model.shown().removeOnCancel)
        model.onEvent(AppointmentDetailEvent.AskCancel)
        model.onEvent(AppointmentDetailEvent.ConfirmCancel)
        assertEquals(listOf("reconcile", "remove"), calendar.calls)
        assertNull(model.panel().working)
    }

    @Test
    fun cancelKeepsTheEventWhenUncheckedHandedOffOrRefused() {
        calendar.section.value = CalendarSection(Kind.LINKED)
        val model = detail()
        model.onEvent(AppointmentDetailEvent.ToggleRemoveOnCancel)
        assertFalse(model.shown().removeOnCancel)
        model.onEvent(AppointmentDetailEvent.AskCancel)
        model.onEvent(AppointmentDetailEvent.ConfirmCancel)
        assertEquals(listOf("reconcile"), calendar.calls)

        val other = detail(AppointmentSamples.PAST_ID)
        data.saveResult = AppointmentSaveResult.Changed
        other.onEvent(AppointmentDetailEvent.AskCancel)
        other.onEvent(AppointmentDetailEvent.ConfirmCancel)
        assertEquals(listOf("reconcile", "reconcile"), calendar.calls)

        data.saveResult = null
        calendar.section.value = CalendarSection(Kind.OPENED_IN_CALENDAR_APP)
        val third = detail(AppointmentSamples.PAST_ID)
        third.onEvent(AppointmentDetailEvent.AskCancel)
        third.onEvent(AppointmentDetailEvent.ConfirmCancel)
        assertFalse("remove" in calendar.calls)
    }

    // Edit

    private fun edit(id: String? = AppointmentSamples.UPCOMING_ID) = make { AppointmentEditViewModel(id, data, clock) }

    @Test
    fun aTextChangeAfterSavingShowsTheUpdateWarningAndContinuePushes() {
        calendar.savedOutcome = CalendarOutcome.NeedsConfirmation
        val model = edit()
        model.onEvent(AppointmentEditEvent.SetOwnTitle("Synthetic title"))
        model.onEvent(AppointmentEditEvent.Save)
        val check = model.state.value as AppointmentEditUiState.CalendarCheck
        assertEquals(CalendarWork.UPDATE, check.warning.work)
        assertEquals(listOf("Synthetic title"), check.warning.warning.preview)
        assertEquals("Synthetic (synthetic@example.invalid)", check.warning.warning.calendarName)
        model.onEvent(AppointmentEditEvent.Save)
        assertEquals(check, model.state.value)
        model.onEvent(AppointmentEditEvent.CalendarContinue)
        assertEquals(listOf("saved", "update"), calendar.calls)
        assertEquals(listOf(check.warning.hash), calendar.hashes)
        assertEquals(AppointmentEditUiState.Saved(AppointmentSamples.UPCOMING_ID, false), model.state.value)
    }

    @Test
    fun cancellingTheUpdateWarningLeavesWithoutAPush() {
        calendar.savedOutcome = CalendarOutcome.NeedsConfirmation
        val model = edit()
        model.onEvent(AppointmentEditEvent.SetShare(ShareField.PLACE, true))
        model.onEvent(AppointmentEditEvent.Save)
        model.onEvent(AppointmentEditEvent.CalendarCancel)
        assertEquals(AppointmentEditUiState.Saved(AppointmentSamples.UPCOMING_ID, false), model.state.value)
        assertEquals(listOf("saved"), calendar.calls)
        assertTrue(data.updated.single().third.share.place)
    }

    @Test
    fun aTimeOnlyChangeOrANewAppointmentShowsNoWarning() {
        val model = edit()
        model.onEvent(AppointmentEditEvent.SetTime(700))
        model.onEvent(AppointmentEditEvent.Save)
        assertEquals(AppointmentEditUiState.Saved(AppointmentSamples.UPCOMING_ID, false), model.state.value)
        assertEquals(listOf("saved"), calendar.calls)
        val created = edit(null)
        created.onEvent(AppointmentEditEvent.Save)
        assertTrue((created.state.value as AppointmentEditUiState.Saved).created)
        assertEquals(listOf("saved"), calendar.calls)
    }

    @Test
    fun anUpdateThatThrowsStillLeavesAndAFailedCalendarReadSkipsTheWarning() {
        calendar.savedOutcome = CalendarOutcome.NeedsConfirmation
        val model = edit()
        model.onEvent(AppointmentEditEvent.Save)
        calendar.failWrite = IllegalStateException("synthetic lock")
        model.onEvent(AppointmentEditEvent.CalendarContinue)
        assertEquals(AppointmentEditUiState.Saved(AppointmentSamples.UPCOMING_ID, false), model.state.value)

        calendar.failWrite = null
        calendar.failSection = IOException("synthetic")
        val other = edit(AppointmentSamples.PAST_ID)
        other.onEvent(AppointmentEditEvent.Save)
        val check = other.state.value as AppointmentEditUiState.CalendarCheck
        assertNull(check.warning.warning.calendarName)
    }

    // List

    private fun list() = make { AppointmentListViewModel(data, clock) }

    private fun AppointmentListViewModel.content() = ((state.value as AppointmentListUiState.Open).content as com.pirlruc.medsilo.ui.records.Load.Ready).value

    @Test
    fun theListReconcilesOnceOnOpenAndShowsEachRowsCalendarBadge() {
        calendar.badges.value = mapOf(AppointmentSamples.UPCOMING_ID to CalendarBadge.CHANGED_IN_CALENDAR)
        val model = list()
        assertEquals(listOf("reconcileOpen"), calendar.calls)
        assertEquals(mapOf(AppointmentSamples.UPCOMING_ID to CalendarBadge.CHANGED_IN_CALENDAR), model.content().calendar)
        calendar.badges.value = mapOf(AppointmentSamples.PAST_ID to CalendarBadge.GONE)
        assertEquals(mapOf(AppointmentSamples.PAST_ID to CalendarBadge.GONE), model.content().calendar)
        model.onEvent(AppointmentListEvent.Search("check"))
        assertEquals(listOf("reconcileOpen"), calendar.calls)
    }

    private fun AppointmentListViewModel.banner() = (state.value as AppointmentListUiState.Open).leftovers

    private val stillThere = LeftoverView("uid-1", 42, 1_800_000_000_000, false, "Europe/Lisbon", stillThere = true)
    private val waiting = LeftoverView("uid-2", null, null, true, null, stillThere = false)

    @Test
    fun theListShowsLeftoversOpensThemByIdAndTriesAgainThroughTheWriter() {
        calendar.leftovers.value = listOf(stillThere, waiting)
        val model = list()
        assertEquals(listOf(stillThere, waiting), model.banner().leftovers)
        model.onEvent(LeftoverEvent.Open(42))
        assertEquals(42L, model.banner().launch)
        // One thing at a time: neither a second open nor a Try again starts while the calendar app opens.
        model.onEvent(LeftoverEvent.TryAgain("uid-1"))
        assertNull(model.banner().working)
        model.onEvent(LeftoverEvent.Launched(false))
        assertNull(model.banner().launch)
        assertEquals(CalendarNote(CalendarNote.Kind.DELETE_IN_CALENDAR_APP), model.banner().note)
        model.onEvent(LeftoverEvent.DismissNote)
        assertNull(model.banner().note)

        val gate = CompletableDeferred<Unit>()
        calendar.gate = gate
        calendar.outcome = CalendarOutcome.Removed(0, 0, waiting = 1)
        model.onEvent(LeftoverEvent.TryAgain("uid-1"))
        assertEquals("uid-1", model.banner().working)
        model.onEvent(LeftoverEvent.TryAgain("uid-1"))
        gate.complete(Unit)
        assertEquals(1, calendar.calls.count { it == "tryAgainLeftover=uid-1" })
        assertNull(model.banner().working)
        assertEquals(CalendarNote(CalendarNote.Kind.WAITING_FOR_SYNC), model.banner().note)

        calendar.leftovers.value = emptyList()
        assertEquals(emptyList<LeftoverView>(), model.banner().leftovers)
    }

    @Test
    fun aTryAgainThatThrowsSaysItFailedAndARefusedOneSaysRemoveItFirst() {
        calendar.leftovers.value = listOf(stillThere)
        val model = list()
        calendar.failWrite = IllegalStateException("synthetic")
        model.onEvent(LeftoverEvent.TryAgain("uid-1"))
        assertEquals(CalendarNote(CalendarNote.Kind.FAILED), model.banner().note)
        calendar.failWrite = null
        calendar.outcome = CalendarOutcome.Busy
        model.onEvent(LeftoverEvent.TryAgain("uid-1"))
        assertEquals(CalendarNote(CalendarNote.Kind.REMOVE_FIRST), model.banner().note)
        model.onEvent(LeftoverEvent.Launched(true))
        assertEquals(CalendarNote(CalendarNote.Kind.REMOVE_FIRST), model.banner().note)
    }

    @Test
    fun aFailedCalendarReadOrReconcileLeavesTheListWithoutBadges() {
        calendar.failSection = IOException("synthetic")
        calendar.failWrite = IllegalStateException("synthetic lock")
        val model = list()
        assertEquals(emptyMap<String, CalendarBadge>(), model.content().calendar)
        assertEquals(emptyList<LeftoverView>(), model.banner().leftovers)
        assertEquals(3, model.content().buckets.upcoming.size + model.content().buckets.past.size)
    }
}
