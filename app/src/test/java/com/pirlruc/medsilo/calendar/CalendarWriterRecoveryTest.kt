package com.pirlruc.medsilo.calendar

import android.app.Application
import com.pirlruc.medsilo.domain.appointment.EventShare
import com.pirlruc.medsilo.domain.appointment.LinkState
import com.pirlruc.medsilo.domain.appointment.Notices
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Crashes at every point, copies made by other apps, a rewritten hidden id, a cleared calendar storage: the next reconcile repairs or leaves alone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class CalendarWriterRecoveryTest {
    private lateinit var rig: WriterRig

    @Before
    fun open() {
        rig = WriterRig()
    }

    @After
    fun close() = rig.close()

    private suspend fun crashAt(point: String, block: suspend () -> Unit) {
        rig.atPoint = { if (it == point) throw Crash() }
        assertTrue(runCatching { block() }.exceptionOrNull() is Crash)
        rig.atPoint = {}
    }

    @Test
    fun aCrashBeforeTheInsertIsFinishedByTheNextReconcileWithTheSameHiddenId(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        crashAt(CalendarPoints.AFTER_PENDING) { rig.add(id) }
        assertEquals(LinkState.PENDING_INSERT, rig.state(id))
        assertEquals(0, rig.port.events.size)
        assertEquals(CalendarResult.Done, rig.writer.reconcile(id))
        assertEquals(LinkState.LINKED, rig.state(id))
        assertEquals(listOf("uid-0"), rig.port.events.map { it.uid })
    }

    @Test
    fun aCrashBetweenTheInsertAndTheCommitAdoptsTheEventAndInsertsNothingMore(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        crashAt(CalendarPoints.AFTER_INSERT) { rig.add(id) }
        assertEquals(LinkState.PENDING_INSERT, rig.state(id))
        assertEquals(1, rig.port.events.size)
        assertEquals(CalendarResult.Done, rig.writer.reconcile(id))
        val link = rig.link(id)!!
        assertEquals(LinkState.LINKED.code, link.state)
        assertEquals(rig.port.events.single().id, link.eventId)
        assertEquals(1, rig.port.count("insert"))
    }

    @Test
    fun aCrashAfterTheCommitLeavesOneLinkedEvent(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        crashAt(CalendarPoints.AFTER_COMMIT) { rig.add(id) }
        assertEquals(CalendarResult.Done, rig.writer.reconcile(id))
        assertEquals(LinkState.LINKED, rig.state(id))
        assertEquals(1, rig.port.events.size)
    }

    @Test
    fun aCrashAfterTheProviderUpdateIsHealedByTheNextReconcileWithNoFalseNotice(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        rig.add(id)
        rig.retime(id, 700)
        crashAt(CalendarPoints.AFTER_UPDATE) { rig.writer.onSaved(id) }
        assertEquals(CalendarResult.Done, rig.writer.reconcile(id))
        val link = rig.link(id)!!
        assertEquals(rig.port.events.single().start, link.writtenStartMs)
        assertEquals(2, link.writtenRevision)
        assertEquals(0, link.notices)
    }

    @Test
    fun aCrashDuringARemoveLeavesPendingDeleteWhichTheNextReconcileFinishes(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        rig.add(id)
        crashAt(CalendarPoints.BEFORE_DELETE) { rig.writer.remove(id) }
        assertEquals(LinkState.PENDING_DELETE, rig.state(id))
        assertEquals(1, rig.port.events.size)
        assertEquals(CalendarResult.Removed(0, 0), rig.writer.reconcile(id))
        assertNull(rig.link(id))
        assertEquals(0, rig.port.events.size)
    }

    @Test
    fun aPendingInsertWhoseTextChangedIsNotInsertedUntilConfirmed(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        crashAt(CalendarPoints.AFTER_PENDING) { rig.add(id) }
        rig.reshare(id, EventShare(ownTitle = "Changed after the warning"))
        assertEquals(CalendarResult.NeedsConfirmation, rig.writer.reconcile(id))
        assertEquals(0, rig.port.count("insert"))
        assertEquals(LinkState.PENDING_INSERT, rig.state(id))
    }

    @Test
    fun aPendingInsertAdoptsOnlyWhatEqualsWhatWasIntended(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        crashAt(CalendarPoints.AFTER_INSERT) { rig.add(id) }
        val ours = rig.port.events.single()
        val exact = rig.port.copyOf(ours)
        val edited = rig.port.copyOf(ours) { it.title = "Edited by another app" }
        rig.writer.reconcile(id)
        assertEquals(listOf(ours.id, edited.id), rig.port.events.map { it.id })
        assertFalse(rig.port.events.any { it.id == exact.id })
        val link = rig.link(id)!!
        assertEquals(ours.id, link.eventId)
        assertTrue(Notices.has(link.notices, Notices.EXTRA_COPY))
    }

    @Test
    fun aPendingInsertWithOnlyAnEditedCopyBecomesGoneAndTouchesNothing(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        crashAt(CalendarPoints.AFTER_INSERT) { rig.add(id) }
        rig.port.events.single().title = "Edited by another app"
        rig.writer.reconcile(id)
        assertEquals(LinkState.GONE, rig.state(id))
        assertEquals(1, rig.port.events.size)
        assertEquals("Edited by another app", rig.port.events.single().title)
        assertTrue(Notices.has(rig.link(id)!!.notices, Notices.EXTRA_COPY))
        assertEquals(1, rig.port.count("insert"))
    }

    @Test
    fun aCancelledAppointmentWithAPendingInsertIsRemovedNotInserted(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        crashAt(CalendarPoints.AFTER_PENDING) { rig.add(id) }
        rig.repo.cancel(id, 1)
        rig.writer.reconcile(id)
        assertNull(rig.link(id))
        assertEquals(0, rig.port.count("insert"))
    }

    @Test
    fun aRefusedReminderLeavesAPendingLinkThatTheNextReconcileAdopts(): Unit = runBlocking {
        rig.enable()
        val id = rig.create(rig.draft(reminder = com.pirlruc.medsilo.domain.appointment.ReminderChoice.ONE_HOUR))
        rig.port.failReminder = true
        assertEquals(CalendarResult.Failed(CalendarPortException.Kind.REFUSED), rig.add(id))
        assertEquals(LinkState.PENDING_INSERT, rig.state(id))
        rig.port.failReminder = false
        assertEquals(CalendarResult.Done, rig.writer.reconcile(id))
        assertEquals(LinkState.LINKED, rig.state(id))
        assertEquals(1, rig.port.events.size)
    }

    @Test
    fun aLosingCommitDeletesItsOwnInsert(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        rig.port.afterInsert = { runBlocking { rig.database.appointmentEventDao().deleteIf(id, "PENDING_INSERT") } }
        assertEquals(CalendarResult.Busy, rig.add(id))
        assertEquals(0, rig.port.events.size)
        assertNull(rig.link(id))
    }

    @Test
    fun anEventThatCannotBeReadBackStaysPendingForTheNextReconcile(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        rig.port.afterInsert = { rig.port.events.single().uid = "rewritten" }
        assertEquals(CalendarResult.Done, rig.add(id))
        assertEquals(LinkState.PENDING_INSERT, rig.state(id))
    }

    // Copies made by other apps

    @Test
    fun areconcileRemovesAnExactCopyAndLeavesAnEditedOneFlagged(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        rig.add(id)
        val ours = rig.port.events.single()
        rig.port.copyOf(ours)
        val edited = rig.port.copyOf(ours) { it.description = "edited" }
        rig.writer.reconcile(id)
        assertEquals(listOf(ours.id, edited.id), rig.port.events.map { it.id })
        assertTrue(Notices.has(rig.link(id)!!.notices, Notices.EXTRA_COPY))
        // Once nothing else is left the notice goes.
        rig.port.events.remove(edited)
        rig.writer.reconcile(id)
        assertFalse(Notices.has(rig.link(id)!!.notices, Notices.EXTRA_COPY))
    }

    @Test
    fun aRowThatOnlyCarriesTheIcsUidIsNeverMatchedOrTouched(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        rig.add(id)
        val icsUid = rig.repo.observe(id).first()!!.icsUid
        val imported = FakeCalendarPort.Event(900, 1, icsUid, null, rig.port.events.single().start, rig.port.events.single().end, false, "Europe/Lisbon", "Appointment")
        rig.port.events += imported
        rig.writer.reconcile(id)
        rig.writer.remove(id)
        assertEquals(listOf(imported), rig.port.events)
        assertFalse(rig.port.events.single().uid == rig.link(id)?.eventUid)
    }

    @Test
    fun aSameIdRowInADifferentCalendarIsLeftWhileTheLinkedOneIsFollowedWhenMovedToAnOwnedCalendar(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        rig.add(id)
        val ours = rig.port.events.single()
        ours.calendarId = 2
        rig.writer.reconcile(id)
        val moved = rig.link(id)!!
        assertEquals(2L, moved.calendarId)
        assertEquals(rig.port.calendars[1].fingerprint, moved.calendarFingerprint)
        assertFalse(Notices.has(moved.notices, Notices.CHANGED_IN_CALENDAR))
        ours.calendarId = 77
        rig.writer.reconcile(id)
        assertTrue(Notices.has(rig.link(id)!!.notices, Notices.CHANGED_IN_CALENDAR))
        assertEquals(2L, rig.link(id)!!.calendarId)
    }

    // Storage cleared, ids rewritten

    @Test
    fun aClearedCalendarStorageIsAdoptedByHiddenIdUnderTheAdoptionRule(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        rig.add(id)
        val ours = rig.port.events.single()
        ours.id = 555
        rig.writer.reconcile(id)
        assertEquals(555L, rig.link(id)!!.eventId)
        assertEquals(LinkState.LINKED, rig.state(id))
        ours.id = 556
        ours.title = "Edited and lost its id"
        rig.writer.reconcile(id)
        assertEquals(LinkState.GONE, rig.state(id))
        assertEquals("Edited and lost its id", ours.title)
        assertEquals(1, rig.port.events.size)
    }

    @Test
    fun aRetiredHiddenIdsExactCopyIsMergedAwayAfterAnAddAgain(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        rig.add(id)
        val old = rig.port.events.single()
        rig.port.events.clear()
        rig.writer.reconcile(id)
        assertEquals(LinkState.GONE, rig.state(id))
        rig.add(id)
        // Calendar storage re-downloads the first event.
        rig.port.events += old
        rig.writer.reconcile(id)
        assertEquals(1, rig.port.events.size)
        assertNotEquals(old.uid, rig.port.events.single().uid)
    }

    @Test
    fun aRewrittenHiddenIdIsFollowedBySyncIdBehindTheLinksOwnFingerprintAndNothingElseIsTouched(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        rig.add(id)
        val ours = rig.port.events.single()
        ours.syncId = "sync-1"
        rig.writer.reconcile(id)
        assertEquals("sync-1", rig.link(id)!!.syncId)
        val stranger = FakeCalendarPort.Event(800, 1, "stranger-uid", "sync-other", ours.start, ours.end, false, ours.zone, ours.title)
        rig.port.events += stranger
        ours.uid = "rewritten-by-sync"
        ours.id = 600
        rig.retime(id, 700)
        assertEquals(CalendarResult.Done, rig.writer.onSaved(id))
        assertEquals(1, rig.port.count("updateBySyncId"))
        val link = rig.link(id)!!
        assertEquals("rewritten-by-sync", link.eventUid)
        assertEquals(600L, link.eventId)
        assertEquals(ours.start, link.writtenStartMs)
        assertEquals("Appointment", stranger.title)
        assertEquals("sync-other", stranger.syncId)
    }

    @Test
    fun aRewrittenHiddenIdWithNoSyncIdIsNotAdoptedAndTheRewrittenRowIsNeverTouched(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        rig.add(id)
        val ours = rig.port.events.single()
        ours.uid = "rewritten"
        ours.id = 601
        rig.writer.reconcile(id)
        assertEquals(LinkState.GONE, rig.state(id))
        assertEquals(listOf("rewritten"), rig.port.events.map { it.uid })
        assertEquals(1, rig.port.count("insert"))
        rig.writer.remove(id)
        assertEquals(1, rig.port.events.size)
    }

    @Test
    fun theSyncIdPathIsNotUsedWhenTheLinksCalendarFingerprintNoLongerMatches(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        rig.add(id)
        val ours = rig.port.events.single()
        ours.syncId = "sync-1"
        rig.writer.reconcile(id)
        // New events go to calendar 2, so the gate is open; calendar 1, where this link lives, is now somebody else's.
        rig.writer.chooseCalendar(rig.port.calendars[1])
        rig.port.calendars[0] = rig.port.calendars[0].copy(accountName = "another-account", ownerAccount = "another-account")
        ours.uid = "rewritten"
        ours.id = 700
        rig.port.calls.clear()
        assertEquals(CalendarResult.Done, rig.writer.reconcile(id))
        assertEquals(0, rig.port.count("findBySyncId") + rig.port.count("updateBySyncId") + rig.port.count("deleteBySyncId"))
        assertEquals(LinkState.GONE, rig.state(id))
        assertEquals(listOf("rewritten"), rig.port.events.map { it.uid })
    }

    // Remove

    @Test
    fun aRemoveDeletesTheLinkedEventAndExactCopiesAndLeavesOtherCopiesCounted(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        rig.add(id)
        val ours = rig.port.events.single()
        rig.port.copyOf(ours)
        val edited = rig.port.copyOf(ours) { it.title = "Edited by another app" }
        assertEquals(CalendarResult.Removed(extraCopies = 1, failed = 0), rig.writer.remove(id))
        assertEquals(listOf(edited.id), rig.port.events.map { it.id })
        assertNull(rig.link(id))
        assertEquals(CalendarResult.NotFound, rig.writer.remove(id))
    }

    @Test
    fun aRemoveThatCannotReachTheProviderStaysPendingAndIsFinishedLater(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        rig.add(id)
        val calls = rig.port.calls.size
        // The gate passes, then the provider refuses the delete.
        rig.atPoint = { if (it == CalendarPoints.BEFORE_DELETE) rig.port.failWith = CalendarPortException.Kind.NO_PERMISSION }
        assertEquals(CalendarResult.Removed(0, 1), rig.writer.remove(id))
        assertTrue(rig.port.calls.size > calls)
        assertEquals(LinkState.PENDING_DELETE, rig.state(id))
        rig.atPoint = {}
        rig.port.failWith = null
        assertEquals(CalendarResult.Removed(0, 0), rig.writer.reconcile(id))
        assertNull(rig.link(id))
    }

    @Test
    fun removingAGoneLinkForgetsItAndAHandedOffOneIsNotRemovable(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        rig.add(id)
        rig.port.events.clear()
        rig.writer.reconcile(id)
        assertEquals(CalendarResult.Done, rig.writer.remove(id))
        assertNull(rig.link(id))
        rig.writer.markHandedOff(id, rig.hashOf(id))
        assertEquals(CalendarResult.NotFound, rig.writer.remove(id))
    }

    @Test
    fun aSyncIdRemoveIsGatedByTheLinksOwnFingerprint(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        rig.add(id)
        val ours = rig.port.events.single()
        ours.syncId = "sync-1"
        rig.writer.reconcile(id)
        ours.id = 900
        ours.uid = "rewritten"
        rig.port.calls.clear()
        assertEquals(CalendarResult.Removed(0, 0), rig.writer.remove(id))
        assertEquals(1, rig.port.count("deleteBySyncId"))
        assertEquals(0, rig.port.events.size)
    }

    @Test
    fun aSyncIdRemoveIsRefusedWhenTheFingerprintDiffers(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        rig.add(id)
        val ours = rig.port.events.single()
        ours.syncId = "sync-1"
        rig.writer.reconcile(id)
        ours.id = 900
        ours.uid = "rewritten"
        // A removal that was recorded earlier must not follow a sync id into a calendar that is no longer the same one.
        rig.writer.chooseCalendar(rig.port.calendars[1])
        rig.port.calendars[0] = rig.port.calendars[0].copy(name = "renamed")
        val entity = rig.link(id)!!
        rig.database.appointmentEventDao().update(entity.copy(state = "PENDING_DELETE"))
        rig.port.calls.clear()
        rig.writer.reconcile(id)
        assertEquals(0, rig.port.count("deleteBySyncId"))
        assertEquals(1, rig.port.events.size)
    }
}
