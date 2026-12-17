package com.pirlruc.medsilo.calendar

import android.app.Application
import com.pirlruc.medsilo.domain.appointment.DirectGate
import com.pirlruc.medsilo.domain.appointment.LinkState
import com.pirlruc.medsilo.domain.appointment.Notices
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The removal that does not stick (V11): a delete the calendar undoes is retried once, then given up as
 * `STILL_IN_CALENDAR`. Time is the order of the test's own calls: the "sync adapter" is [FakeCalendarPort.purge] and
 * [FakeCalendarPort.undelete], and the hook point [CalendarPoints.AFTER_DELETE] sits between the delete and the probe. No sleeps.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class CalendarWriterRemovalTest {
    private lateinit var rig: WriterRig

    @Before
    fun open() {
        rig = WriterRig()
        rig.port.softDeleteSynced = true
    }

    @After
    fun close() = rig.close()

    /** An appointment linked to an event the calendar has already synced (it has a sync id). */
    private suspend fun syncedLink(): Pair<String, FakeCalendarPort.Event> {
        rig.enable()
        val id = rig.create()
        rig.add(id)
        val event = rig.port.events.single()
        event.syncId = "sync-1"
        return id to event
    }

    private suspend fun deletes() = rig.port.count("deleteOwn")

    @Test
    fun aDeleteTheCalendarUndoesIsRetriedOnceThenGivenUpAsStillInCalendar(): Unit = runBlocking {
        val (id, event) = syncedLink()
        assertEquals(CalendarResult.Removed(0, 0, waiting = 1), rig.writer.remove(id))
        assertEquals(LinkState.PENDING_DELETE, rig.state(id))
        assertEquals(1, rig.link(id)!!.deleteTries)
        assertEquals("sync-1", rig.link(id)!!.syncId)
        assertEquals(1, deletes())

        rig.port.undelete(event)
        assertEquals(CalendarResult.Removed(0, 0, waiting = 1), rig.writer.reconcile(id))
        assertEquals(2, rig.link(id)!!.deleteTries)
        assertEquals(2, deletes())
        assertEquals(LinkState.PENDING_DELETE, rig.state(id))

        rig.port.undelete(event)
        assertEquals(CalendarResult.Removed(0, 0, stillThere = 1), rig.writer.reconcile(id))
        assertEquals(LinkState.STILL_IN_CALENDAR, rig.state(id))
        assertEquals(2, deletes())

        // No more writes, however often it is looked at.
        rig.writer.reconcile(id)
        rig.writer.reconcile(id)
        assertEquals(2, deletes())
        assertEquals(0, rig.port.count("deleteBySyncId") + rig.port.count("deleteExact"))
        assertEquals(LinkState.STILL_IN_CALENDAR, rig.state(id))
    }

    @Test
    fun removeAllOnAStillInCalendarLinkIssuesNoDeleteAndReportsItStillThere(): Unit = runBlocking {
        val (id, event) = syncedLink()
        rig.writer.remove(id)
        rig.port.undelete(event)
        rig.writer.reconcile(id)
        rig.port.undelete(event)
        rig.writer.reconcile(id)
        assertEquals(LinkState.STILL_IN_CALENDAR, rig.state(id))
        val before = rig.port.calls.count { it.startsWith("delete") }
        event.title = "Edited in the calendar app"

        assertEquals(CalendarResult.Removed(0, 0, stillThere = 1), rig.writer.remove(id))
        assertEquals(before, rig.port.calls.count { it.startsWith("delete") })
        assertTrue(rig.port.events.single { it.id == event.id }.let { !it.deleted })
        assertEquals(LinkState.STILL_IN_CALENDAR, rig.state(id))
    }

    @Test
    fun aRemovalIsNeverForgottenWhileTheRowIsOnlySoftDeletedAndEndsWhenItIsPurged(): Unit = runBlocking {
        val (id, event) = syncedLink()
        rig.writer.remove(id)
        repeat(3) { assertEquals(CalendarResult.Removed(0, 0, waiting = 1), rig.writer.reconcile(id)) }
        assertEquals(LinkState.PENDING_DELETE, rig.state(id))
        assertEquals(1, deletes())

        rig.port.purge(event)
        assertEquals(CalendarResult.Removed(0, 0), rig.writer.reconcile(id))
        assertNull(rig.link(id))
    }

    @Test
    fun aLocalRowThatNeverSyncedIsHardDeletedAndForgottenAtOnce(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        rig.add(id)
        assertEquals(CalendarResult.Removed(0, 0), rig.writer.remove(id))
        assertNull(rig.link(id))
        assertTrue(rig.port.events.isEmpty())
    }

    @Test
    fun aRowThePersonEditedAfterItCameBackIsNeverDeletedByARetry(): Unit = runBlocking {
        val (id, event) = syncedLink()
        rig.writer.remove(id)
        rig.port.undelete(event)
        event.title = "Edited in the calendar app"
        assertEquals(CalendarResult.Removed(0, 0, stillThere = 1), rig.writer.reconcile(id))
        val link = rig.link(id)!!
        assertEquals(LinkState.STILL_IN_CALENDAR.code, link.state)
        assertTrue(Notices.has(link.notices, Notices.CHANGED_IN_CALENDAR))
        assertEquals(1, deletes())
        assertEquals("Edited in the calendar app", rig.port.events.single().title)
    }

    @Test
    fun tryAgainAllowsExactlyOneMoreDeleteAndSkipsAnEditedRow(): Unit = runBlocking {
        val (id, event) = syncedLink()
        rig.writer.remove(id)
        rig.port.undelete(event)
        rig.writer.reconcile(id)
        rig.port.undelete(event)
        rig.writer.reconcile(id)
        assertEquals(LinkState.STILL_IN_CALENDAR, rig.state(id))
        assertEquals(2, deletes())

        assertEquals(CalendarResult.Removed(0, 0, waiting = 1), rig.writer.tryAgain(id))
        assertEquals(3, deletes())
        assertEquals(LinkState.PENDING_DELETE, rig.state(id))
        rig.port.undelete(event)
        assertEquals(CalendarResult.Removed(0, 0, stillThere = 1), rig.writer.reconcile(id))
        assertEquals(LinkState.STILL_IN_CALENDAR, rig.state(id))
        assertEquals(3, deletes())

        event.title = "Edited"
        assertEquals(CalendarResult.Removed(0, 0, stillThere = 1), rig.writer.tryAgain(id))
        assertEquals(3, deletes())
        assertTrue(Notices.has(rig.link(id)!!.notices, Notices.CHANGED_IN_CALENDAR))
    }

    @Test
    fun aLinkInStillInCalendarIsForgottenWhenThePersonDeletesTheEventInTheCalendarApp(): Unit = runBlocking {
        val (id, event) = syncedLink()
        rig.writer.remove(id)
        rig.port.undelete(event)
        rig.writer.reconcile(id)
        rig.port.undelete(event)
        rig.writer.reconcile(id)
        rig.port.purge(event)
        assertEquals(CalendarResult.Removed(0, 0), rig.writer.reconcile(id))
        assertNull(rig.link(id))
    }

    @Test
    fun removeAndTryAgainRefuseWhatTheyCannotDo(): Unit = runBlocking {
        val (id, event) = syncedLink()
        assertEquals(CalendarResult.NotFound, rig.writer.tryAgain(id))
        assertEquals(CalendarResult.NotFound, rig.writer.tryAgain("missing"))
        rig.writer.remove(id)
        rig.port.undelete(event)
        rig.writer.reconcile(id)
        rig.port.undelete(event)
        rig.writer.reconcile(id)
        val before = deletes()
        assertEquals(CalendarResult.Removed(0, 0, stillThere = 1), rig.writer.remove(id))
        assertEquals(before, deletes())
        rig.writer.setDirectEnabled(false)
        assertEquals(CalendarResult.NotReady(DirectGate.DIRECT_OFF), rig.writer.tryAgain(id))
        // Add again, hand-off and edits are refused while the event may still be there.
        rig.writer.setDirectEnabled(true)
        assertEquals(CalendarResult.Busy, rig.add(id))
        assertEquals(CalendarResult.Busy, rig.writer.markHandedOff(id, rig.hashOf(id)))
        assertEquals(CalendarResult.Done, rig.writer.onSaved(id))
    }

    @Test
    fun aCrashBetweenTheDeleteAndTheProbeLeavesOneTryUsedAndTheNextReconcileFinishes(): Unit = runBlocking {
        val (id, _) = syncedLink()
        rig.atPoint = { if (it == CalendarPoints.AFTER_DELETE) throw Crash() }
        assertTrue(runCatching { rig.writer.remove(id) }.exceptionOrNull() is Crash)
        rig.atPoint = {}
        assertEquals(LinkState.PENDING_DELETE, rig.state(id))
        assertEquals(1, rig.link(id)!!.deleteTries)
        // The row is soft-deleted: wait. When the calendar purges it the link ends.
        assertEquals(CalendarResult.Removed(0, 0, waiting = 1), rig.writer.reconcile(id))
        rig.port.purge(rig.port.events.single())
        assertEquals(CalendarResult.Removed(0, 0), rig.writer.reconcile(id))
        assertNull(rig.link(id))
    }

    @Test
    fun aProviderFailureKeepsThePendingRemovalAndCountsOnce(): Unit = runBlocking {
        val (id, _) = syncedLink()
        rig.atPoint = { if (it == CalendarPoints.BEFORE_DELETE) rig.port.failWith = CalendarPortException.Kind.FAILED }
        assertEquals(CalendarResult.Removed(0, 1), rig.writer.remove(id))
        assertEquals(LinkState.PENDING_DELETE, rig.state(id))
        rig.port.failWith = null
        rig.atPoint = {}
        assertEquals(CalendarResult.Removed(0, 0, waiting = 1), rig.writer.reconcile(id))
    }

    @Test
    fun theSyncIdIsRecordedByTheProbeEvenWhenTheLinkNeverSawOne(): Unit = runBlocking {
        val (id, _) = syncedLink()
        assertNull(rig.link(id)!!.syncId)
        rig.writer.remove(id)
        assertEquals("sync-1", rig.link(id)!!.syncId)
    }

    @Test
    fun aRowWhoseHiddenIdWasRewrittenIsFoundBySyncIdAndNotCalledGone(): Unit = runBlocking {
        val (id, event) = syncedLink()
        rig.writer.reconcile(id)
        assertEquals("sync-1", rig.link(id)!!.syncId)
        event.uid = "sync-1@google.com"
        assertEquals(CalendarResult.Done, rig.writer.reconcile(id))
        val link = rig.link(id)!!
        assertEquals(LinkState.LINKED.code, link.state)
        assertEquals("sync-1@google.com", link.eventUid)
        assertTrue(rig.port.count("findBySyncId") > 0)
    }

    @Test
    fun aRemovalFindsTheSoftDeletedRowBySyncIdWhenTheHiddenIdWasRewritten(): Unit = runBlocking {
        val (id, event) = syncedLink()
        rig.writer.reconcile(id)
        event.uid = "sync-1@google.com"
        rig.writer.remove(id)
        // The delete went by sync id, the probe saw the soft-deleted row by sync id: still waiting, not forgotten.
        assertTrue(event.deleted)
        assertEquals(LinkState.PENDING_DELETE, rig.state(id))
        assertEquals(CalendarResult.Removed(0, 0, waiting = 1), rig.writer.reconcile(id))
    }

    @Test
    fun whenNeitherTheIdsNorTheSyncIdMatchTheLinkIsGoneNotRemoved(): Unit = runBlocking {
        val (id, event) = syncedLink()
        rig.writer.reconcile(id)
        event.uid = "somebody-else"
        event.syncId = "other"
        rig.writer.reconcile(id)
        assertEquals(LinkState.GONE, rig.state(id))
        // Nothing was deleted on a guess.
        assertEquals(0, deletes())
        assertEquals(1, rig.port.events.size)
    }

    // Leftovers

    @Test
    fun deletingTheAppointmentBeforeTheRemovalIsConfirmedKeepsTheEventAsALeftover(): Unit = runBlocking {
        val (id, event) = syncedLink()
        val result = rig.writer.forgetAndDelete(id)
        assertEquals(CalendarResult.Deleted(0, leftover = true), result)
        assertNull(rig.link(id))
        val leftover = rig.writer.observeLeftovers().first().single()
        assertEquals("", leftover.appointmentId)
        assertEquals(LinkState.PENDING_DELETE, leftover.state)
        assertEquals(event.id, leftover.eventId)
        assertEquals("sync-1", leftover.syncId)
        assertEquals(event.start, leftover.written!!.startMs)

        assertEquals(CalendarResult.Done, rig.writer.reconcileLeftovers())
        assertEquals(1, rig.writer.observeLeftovers().first().size)
        rig.port.purge(event)
        rig.writer.reconcileLeftovers()
        assertTrue(rig.writer.observeLeftovers().first().isEmpty())
    }

    @Test
    fun aLeftoverIsRetriedOnceGivenUpAndCanTryAgain(): Unit = runBlocking {
        val (id, event) = syncedLink()
        rig.writer.forgetAndDelete(id)
        val uid = checkNotNull(rig.writer.observeLeftovers().first().single().eventUid)
        rig.port.undelete(event)
        rig.writer.reconcileLeftovers()
        assertEquals(2, deletes())
        rig.port.undelete(event)
        rig.writer.reconcileLeftovers()
        assertEquals(LinkState.STILL_IN_CALENDAR, rig.writer.observeLeftovers().first().single().state)
        rig.writer.reconcileLeftovers()
        assertEquals(2, deletes())

        assertEquals(CalendarResult.NotFound, rig.writer.tryAgainLeftover("missing"))
        assertEquals(CalendarResult.Removed(0, 0, waiting = 1), rig.writer.tryAgainLeftover(uid))
        assertEquals(3, deletes())
        assertEquals(LinkState.PENDING_DELETE, rig.writer.observeLeftovers().first().single().state)
        assertEquals(CalendarResult.NotFound, rig.writer.tryAgainLeftover(uid))
        rig.port.undelete(event)
        rig.writer.reconcileLeftovers()
        rig.port.purge(event)
        rig.writer.reconcileLeftovers()
        assertTrue(rig.writer.observeLeftovers().first().isEmpty())
    }

    @Test
    fun deletingAnAppointmentWhoseEventCameBackMakesAStillInCalendarLeftoverWithoutNewWrites(): Unit = runBlocking {
        val (id, event) = syncedLink()
        rig.writer.remove(id)
        rig.port.undelete(event)
        rig.writer.reconcile(id)
        rig.port.undelete(event)
        rig.writer.reconcile(id)
        val before = deletes()
        assertEquals(CalendarResult.Deleted(0, leftover = true), rig.writer.forgetAndDelete(id))
        assertEquals(before, deletes())
        assertEquals(LinkState.STILL_IN_CALENDAR, rig.writer.observeLeftovers().first().single().state)
        assertEquals(CalendarResult.NotReady(DirectGate.DIRECT_OFF), rig.writer.setDirectEnabled(false).let { rig.writer.tryAgainLeftover(rig.writer.observeLeftovers().first().single().eventUid!!) })
        assertEquals(CalendarResult.Done, rig.writer.reconcileLeftovers())
    }

    @Test
    fun deletingAnAppointmentWhoseDeleteStuckLeavesNoLeftover(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        rig.add(id)
        assertEquals(CalendarResult.Deleted(0), rig.writer.forgetAndDelete(id))
        assertTrue(rig.writer.observeLeftovers().first().isEmpty())
        assertTrue(rig.port.events.isEmpty())
    }

    @Test
    fun aDeleteWhoseRowTheCalendarPutBackAtOnceIsStillTrackedAsALeftover(): Unit = runBlocking {
        val (id, event) = syncedLink()
        rig.atPoint = { if (it == CalendarPoints.AFTER_DELETE) rig.port.undelete(event) }
        assertEquals(CalendarResult.Deleted(0, leftover = true), rig.writer.forgetAndDelete(id))
        rig.atPoint = {}
        // The delete did not take: one try is used, the leftover waits for the next reconcile to retry.
        assertEquals(LinkState.PENDING_DELETE, rig.writer.observeLeftovers().first().single().state)
        assertEquals(1, rig.writer.observeLeftovers().first().single().deleteTries)
    }

    @Test
    fun aClosedGateBlocksTheAppointmentDeleteUnlessItIsForced(): Unit = runBlocking {
        val (id, _) = syncedLink()
        rig.writer.setDirectEnabled(false)
        assertEquals(CalendarResult.NotReady(DirectGate.DIRECT_OFF), rig.writer.forgetAndDelete(id))
        assertEquals(CalendarResult.Done, rig.writer.reconcileLeftovers())
        assertEquals(CalendarResult.Deleted(0), rig.writer.forgetAndDelete(id, anyway = true))
        assertTrue(rig.writer.observeLeftovers().first().isEmpty())
    }

    @Test
    fun aFailedProbeBeforeTheDeleteBlocksIt(): Unit = runBlocking {
        val (id, _) = syncedLink()
        rig.atPoint = { if (it == CalendarPoints.BEFORE_DELETE) rig.port.failWith = CalendarPortException.Kind.FAILED }
        assertEquals(CalendarResult.Removed(0, 1), rig.writer.forgetAndDelete(id))
        assertEquals(LinkState.PENDING_DELETE, rig.state(id))
    }

    @Test
    fun theSectionOfAStuckLinkCarriesTheEventIdForOpenInCalendar(): Unit = runBlocking {
        val (id, event) = syncedLink()
        rig.writer.remove(id)
        rig.port.undelete(event)
        rig.writer.reconcile(id)
        rig.port.undelete(event)
        rig.writer.reconcile(id)
        val section = rig.writer.observeSection(id).first()!!
        assertEquals(com.pirlruc.medsilo.domain.appointment.CalendarSection.Kind.STILL_IN_CALENDAR, section.kind)
        assertEquals(event.id, section.eventId)
        assertTrue(section.canRetry)
    }
}
