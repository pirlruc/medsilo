package com.pirlruc.medsilo.ui.appointments

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import com.pirlruc.medsilo.data.AppointmentSaveResult
import com.pirlruc.medsilo.domain.appointment.AppointmentStatus
import com.pirlruc.medsilo.domain.appointment.ReminderChoice
import com.pirlruc.medsilo.ui.records.Load
import com.pirlruc.medsilo.ui.records.createdIn
import java.io.IOException
import java.time.Instant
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

/** Every appointment view model on the fake: loading, the clock, writes, failures, and the terminal wipe on vault close. */
@OptIn(ExperimentalCoroutinesApi::class)
class AppointmentViewModelsTest {
    private val data = FakeAppointmentsData()
    private val clock = FakeAppointmentClock()
    private val stores = mutableListOf<ViewModelStore>()

    /** Each model gets its own store: one store holds one model per class. */
    private inline fun <reified T : ViewModel> make(crossinline create: () -> T): T = createdIn(ViewModelStore().also { stores += it }, create)

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        data.appointments.value = listOf(AppointmentSamples.upcoming, AppointmentSamples.past, AppointmentSamples.cancelled)
    }

    @After
    fun tearDown() {
        stores.forEach(ViewModelStore::clear)
        Dispatchers.resetMain()
    }

    private fun list() = make { AppointmentListViewModel(data, clock) }

    private fun AppointmentListViewModel.content(): AppointmentListContent = ((state.value as AppointmentListUiState.Open).content as Load.Ready).value

    // List

    @Test
    fun theListSplitsUpcomingAndPastAndMarksLinkedAppointments() {
        data.links.value = mapOf(AppointmentSamples.PAST_ID to "r1")
        val content = list().content()
        assertEquals(listOf(AppointmentSamples.UPCOMING_ID, AppointmentSamples.CANCELLED_ID), content.buckets.upcoming.map { it.id })
        assertEquals(listOf(AppointmentSamples.PAST_ID), content.buckets.past.map { it.id })
        assertEquals(setOf(AppointmentSamples.PAST_ID), content.linked)
        assertEquals(AppointmentSamples.LISBON, content.deviceZone)
    }

    @Test
    fun anOpenListMovesAnAppointmentToPastWhenTheClockPassesItsEnd() {
        val model = list()
        assertEquals(2, model.content().buckets.upcoming.size)
        // The upcoming one is tomorrow 10:00-10:30 in Lisbon (UTC in winter).
        clock.instant = Instant.parse("2026-12-16T10:31:00Z")
        assertEquals(2, model.content().buckets.upcoming.size)
        clock.tick()
        assertEquals(listOf(AppointmentSamples.CANCELLED_ID), model.content().buckets.upcoming.map { it.id })
        assertEquals(listOf(AppointmentSamples.UPCOMING_ID, AppointmentSamples.PAST_ID), model.content().buckets.past.map { it.id })
    }

    @Test
    fun searchQueriesAgainAndClearSearchShowsEverything() {
        val model = list()
        model.onEvent(AppointmentListEvent.Search("eye"))
        assertEquals("eye", (model.state.value as AppointmentListUiState.Open).query)
        assertEquals(listOf(AppointmentSamples.CANCELLED_ID), model.content().buckets.upcoming.map { it.id })
        assertTrue(model.content().buckets.past.isEmpty())
        model.onEvent(AppointmentListEvent.Search("nothing like this"))
        assertTrue(model.content().isEmpty)
        model.onEvent(AppointmentListEvent.ClearSearch)
        assertEquals("", (model.state.value as AppointmentListUiState.Open).query)
        assertEquals(3, model.content().buckets.upcoming.size + model.content().buckets.past.size)
        assertEquals(listOf("", "eye", "nothing like this", ""), data.queries)
    }

    @Test
    fun aFailedReadShowsRetryAndTheVaultCloseIsTerminal() {
        data.failRead = IOException("synthetic")
        val model = list()
        assertEquals(Load.Failed, (model.state.value as AppointmentListUiState.Open).content)
        data.failRead = null
        model.onEvent(AppointmentListEvent.Retry)
        assertEquals(3, model.content().buckets.upcoming.size + model.content().buckets.past.size)
        data.closeVault()
        assertEquals(AppointmentListUiState.Closed, model.state.value)
        model.onEvent(AppointmentListEvent.Search("eye"))
        data.appointments.value = emptyList()
        clock.tick()
        assertEquals(AppointmentListUiState.Closed, model.state.value)
        stores.forEach(ViewModelStore::clear)
        assertEquals(0, data.watchers)
    }

    // Detail

    private fun detail(id: String = AppointmentSamples.UPCOMING_ID) = make { AppointmentDetailViewModel(id, data, clock) }

    private fun AppointmentDetailViewModel.shown() = state.value as AppointmentDetailUiState.Shown

    @Test
    fun theDetailShowsTheRecordLinkPastAndOtherZoneAndFollowsChanges() {
        data.appointments.value += AppointmentSamples.otherZone
        data.links.value = mapOf(AppointmentSamples.PAST_ID to "r1")
        val past = detail(AppointmentSamples.PAST_ID).shown().view
        assertTrue(past.past)
        assertEquals("r1", past.recordId)
        assertFalse(past.otherZone)
        val other = detail(AppointmentSamples.OTHER_ZONE_ID).shown().view
        assertTrue(other.otherZone)
        assertFalse(other.past)
        val model = detail()
        assertFalse(model.shown().view.canRecordVisit)
        clock.instant = Instant.parse("2026-12-17T00:00:00Z")
        clock.tick()
        assertTrue(model.shown().view.canRecordVisit)
        data.appointments.value = data.appointments.value.filterNot { it.id == AppointmentSamples.UPCOMING_ID }
        assertEquals(AppointmentDetailUiState.Missing, model.state.value)
    }

    @Test
    fun aFailedDetailReadRetries() {
        data.failRead = IOException("synthetic")
        val model = detail()
        assertEquals(AppointmentDetailUiState.Failed, model.state.value)
        data.failRead = null
        model.onEvent(AppointmentDetailEvent.Retry)
        assertEquals(AppointmentSamples.upcoming, model.shown().view.appointment)
    }

    @Test
    fun cancelNamesTheLoadedRevisionAndShowsTheResult() {
        val model = detail()
        model.onEvent(AppointmentDetailEvent.ConfirmCancel)
        assertTrue(data.cancelled.isEmpty())
        model.onEvent(AppointmentDetailEvent.AskCancel)
        val gate = CompletableDeferred<Unit>()
        data.gate = gate
        model.onEvent(AppointmentDetailEvent.ConfirmCancel)
        assertTrue(model.shown().busy)
        gate.complete(Unit)
        assertEquals(listOf(AppointmentSamples.UPCOMING_ID to 1), data.cancelled)
        assertFalse(model.shown().busy)
        assertTrue(model.shown().view.cancelled)
        assertEquals(AppointmentStatus.CANCELLED, data.appointments.value.first { it.id == AppointmentSamples.UPCOMING_ID }.status)
    }

    @Test
    fun aCancelThatThrowsOrLosesARaceSaysSo() {
        val model = detail()
        data.saveResult = AppointmentSaveResult.Changed
        model.onEvent(AppointmentDetailEvent.AskCancel)
        model.onEvent(AppointmentDetailEvent.ConfirmCancel)
        assertEquals(AppointmentMessage.CANCEL_CHANGED, model.shown().message)
        data.saveResult = null
        data.failWrite = IllegalStateException("synthetic closed")
        model.onEvent(AppointmentDetailEvent.AskCancel)
        model.onEvent(AppointmentDetailEvent.ConfirmCancel)
        assertEquals(AppointmentMessage.NOT_DONE, model.shown().message)
    }

    @Test
    fun deleteGoesThroughTheRepositoryAndEndsDeleted() {
        val model = detail()
        model.onEvent(AppointmentDetailEvent.AskDelete)
        model.onEvent(AppointmentDetailEvent.ConfirmDelete)
        assertEquals(listOf(AppointmentSamples.UPCOMING_ID), data.deleted)
        assertEquals(AppointmentDetailUiState.Deleted, model.state.value)
    }

    @Test
    fun theDetailIsWipedWhenTheVaultCloses() {
        val model = detail()
        val gate = CompletableDeferred<Unit>()
        data.gate = gate
        model.onEvent(AppointmentDetailEvent.AskDelete)
        model.onEvent(AppointmentDetailEvent.ConfirmDelete)
        data.closeVault()
        gate.complete(Unit)
        assertEquals(AppointmentDetailUiState.Closed, model.state.value)
        assertTrue(data.deleted.isEmpty())
    }

    // Edit

    private fun edit(id: String? = AppointmentSamples.UPCOMING_ID) = make { AppointmentEditViewModel(id, data, clock) }

    private fun AppointmentEditViewModel.editing() = state.value as AppointmentEditUiState.Editing

    @Test
    fun aNewAppointmentStartsBlankAndIsCreated() {
        val model = edit(null)
        val form = model.editing().form
        assertTrue(form.isNew)
        assertEquals(AppointmentSamples.TODAY.plusDays(1).toEpochDay(), form.dateEpochDay)
        model.onEvent(AppointmentEditEvent.SetReason("  Synthetic dentist  "))
        model.onEvent(AppointmentEditEvent.Save)
        val saved = model.state.value as AppointmentEditUiState.Saved
        assertTrue(saved.created)
        assertEquals("Synthetic dentist", data.appointments.value.first { it.id == saved.id }.reason)
        assertEquals(1, data.created.size)
    }

    @Test
    fun anEditNamesTheLoadedRevisionAndShowsTheReminderOnlyInDirectMode() {
        val model = edit()
        assertFalse(model.editing().directMode)
        data.directMode.value = true
        assertTrue(model.editing().directMode)
        model.onEvent(AppointmentEditEvent.SetReminder(ReminderChoice.ONE_HOUR))
        model.onEvent(AppointmentEditEvent.Save)
        assertEquals(AppointmentEditUiState.Saved(AppointmentSamples.UPCOMING_ID, false), model.state.value)
        val (id, revision, draft) = data.updated.single()
        assertEquals(AppointmentSamples.UPCOMING_ID to 1, id to revision)
        assertEquals(ReminderChoice.ONE_HOUR, draft.reminder)
    }

    @Test
    fun changedElsewhereOffersAReloadThatReadsTheStoredAppointment() {
        val model = edit()
        model.onEvent(AppointmentEditEvent.SetReason("My synthetic edit"))
        data.appointments.value = data.appointments.value.map {
            if (it.id == AppointmentSamples.UPCOMING_ID) it.copy(reason = "Their synthetic edit", revision = 2) else it
        }
        model.onEvent(AppointmentEditEvent.Save)
        assertEquals(AppointmentMessage.CHANGED, model.editing().message)
        assertEquals("My synthetic edit", model.editing().form.reason)
        data.directMode.value = true
        model.onEvent(AppointmentEditEvent.Reload)
        assertEquals("Their synthetic edit", model.editing().form.reason)
        assertEquals(2, model.editing().form.revision)
        assertNull(model.editing().message)
        assertTrue(model.editing().directMode)
        model.onEvent(AppointmentEditEvent.Save)
        assertEquals(AppointmentEditUiState.Saved(AppointmentSamples.UPCOMING_ID, false), model.state.value)
    }

    @Test
    fun aMissingAppointmentAndAFailedReadShowMissing() {
        assertEquals(AppointmentEditUiState.Missing, edit("gone").state.value)
        data.failRead = IOException("synthetic")
        assertEquals(AppointmentEditUiState.Missing, make { AppointmentEditViewModel(AppointmentSamples.PAST_ID, data, clock) }.state.value)
    }

    @Test
    fun aSaveThatThrowsKeepsTheDraftAndTheVaultCloseWipesIt() {
        val model = edit()
        model.onEvent(AppointmentEditEvent.SetNotes("Synthetic note"))
        data.failWrite = IllegalStateException("synthetic closed")
        model.onEvent(AppointmentEditEvent.Save)
        assertEquals(AppointmentMessage.FAILED, model.editing().message)
        assertEquals("Synthetic note", model.editing().form.notes)
        val gate = CompletableDeferred<Unit>()
        data.gate = gate
        data.failWrite = null
        model.onEvent(AppointmentEditEvent.Save)
        assertTrue(model.editing().busy)
        data.closeVault()
        gate.complete(Unit)
        assertEquals(AppointmentEditUiState.Closed, model.state.value)
        model.onEvent(AppointmentEditEvent.Reload)
        assertEquals(AppointmentEditUiState.Closed, model.state.value)
        assertTrue(data.updated.isEmpty())
    }
}
