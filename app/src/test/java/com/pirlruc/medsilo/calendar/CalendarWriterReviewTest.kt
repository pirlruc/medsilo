package com.pirlruc.medsilo.calendar

import android.app.Application
import android.database.sqlite.SQLiteException
import com.pirlruc.medsilo.domain.appointment.LinkState
import com.pirlruc.medsilo.runIgnoringFailure
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Regression tests for the MS-050-T2a-2 critical review (M1, M2, M3, L1, L3, L4). Synthetic data only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class CalendarWriterReviewTest {
    private lateinit var rig: WriterRig

    @Before
    fun open() {
        rig = WriterRig()
    }

    @After
    fun close() = rig.close()

    private suspend fun crashAt(point: String, block: suspend () -> Unit) {
        rig.atPoint = { if (it == point) throw Crash() }
        runIgnoringFailure { block() }
        rig.atPoint = {}
    }

    private val forbiddenSyncCalls = listOf("deleteBySyncId", "updateBySyncId", "findBySyncId")

    @Test
    fun aRecoveryInsertAfterATimeOnlyEditIsStillAdoptedAfterASecondInterruption(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        crashAt(CalendarPoints.AFTER_PENDING) { rig.add(id) }
        assertEquals(LinkState.PENDING_INSERT, rig.state(id))
        rig.retime(id, 720)
        crashAt(CalendarPoints.AFTER_INSERT) { rig.writer.reconcile(id) }
        assertEquals(1, rig.port.events.size)
        val stored = checkNotNull(rig.link(id))
        assertEquals(rig.port.events.single().start, stored.writtenStartMs)
        rig.writer.reconcile(id)
        assertEquals(LinkState.LINKED, rig.state(id))
        assertEquals(0, rig.link(id)?.notices)
        assertEquals(1, rig.port.events.size)
        assertEquals(CalendarResult.Removed(0, 0), rig.writer.remove(id))
        assertEquals(0, rig.port.events.size)
    }

    @Test
    fun anEventLeftByTwoInterruptionsIsStillRemovedWhenTheLinkIsGone(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        crashAt(CalendarPoints.AFTER_PENDING) { rig.add(id) }
        rig.retime(id, 720)
        crashAt(CalendarPoints.AFTER_INSERT) { rig.writer.reconcile(id) }
        assertEquals(CalendarResult.Removed(0, 0), rig.writer.remove(id))
        assertEquals(0, rig.port.events.size)
    }

    @Test
    fun aRefusedRecoveryInsertKeepsTheRetiredIds(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        rig.add(id)
        rig.port.events.clear()
        rig.writer.reconcile(id)
        crashAt(CalendarPoints.AFTER_PENDING) { rig.add(id) }
        assertEquals("uid-0", rig.link(id)?.retiredEventUids)
        rig.port.failInsert = true
        assertEquals(CalendarResult.Failed(CalendarPortException.Kind.REFUSED), rig.writer.reconcile(id))
        assertNotNull(rig.link(id))
        assertEquals(LinkState.GONE, rig.state(id))
        assertEquals("uid-0", rig.link(id)?.retiredEventUids)
    }

    @Test
    fun aProviderDatabaseErrorIsAFailedResultAndNeverEscapesTheWriter(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        val throwing = object : CalendarPort by rig.port {
            override fun insert(calendarId: Long, fields: EventFields, eventUid: String): Long? = throw SQLiteException("disk I/O error")
        }
        val writer = rig.newWriter(rig.vault, throwing)
        assertEquals(CalendarResult.Failed(CalendarPortException.Kind.FAILED), writer.add(id, rig.hashOf(id)))
        assertEquals(LinkState.PENDING_INSERT, rig.state(id))
        assertEquals(CalendarResult.Failed(CalendarPortException.Kind.FAILED), writer.reconcile(id))
    }

    private suspend fun linkedWithSyncIdInRepickedCalendar(): String {
        rig.enable()
        val id = rig.create()
        rig.add(id)
        val stored = checkNotNull(rig.link(id))
        rig.port.events.single().syncId = "sync-1"
        rig.database.appointmentEventDao().replaceIf(LinkState.LINKED.code, stored.copy(syncId = "sync-1", eventId = 999))
        // Calendar storage was renumbered: calendar 1 is now another calendar, and that one is chosen.
        rig.port.calendars[0] = CalendarInfo(1, "LOCAL", "other", "other", "other-name", "Other")
        rig.writer.chooseCalendar(rig.port.calendars[0])
        rig.port.calls.clear()
        return id
    }

    @Test
    fun removeNeverUsesASyncIdInACalendarWhoseIdentityIsNotTheLinks(): Unit = runBlocking {
        val id = linkedWithSyncIdInRepickedCalendar()
        rig.writer.remove(id)
        assertEquals(emptyList<String>(), rig.port.calls.filter { it in forbiddenSyncCalls })
        assertTrue(rig.port.calls.contains("calendarFingerprint"))
    }

    @Test
    fun reconcileNeverUsesASyncIdInACalendarWhoseIdentityIsNotTheLinks(): Unit = runBlocking {
        val id = linkedWithSyncIdInRepickedCalendar()
        rig.writer.reconcile(id)
        assertEquals(emptyList<String>(), rig.port.calls.filter { it in forbiddenSyncCalls })
        assertTrue(rig.port.calls.contains("calendarFingerprint"))
    }

    @Test
    fun aClosedSessionMakesNoFurtherProviderWrite(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        rig.atPoint = { if (it == CalendarPoints.AFTER_PENDING) rig.job.cancel() }
        runIgnoringFailure { rig.add(id) }
        assertEquals(0, rig.port.count("insert"))
        assertEquals(0, rig.port.events.size)
    }

    @Test
    fun aCopyEditedAfterItWasCheckedIsNotDeleted(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        rig.add(id)
        val copy = rig.port.copyOf(rig.port.events.single())
        rig.port.afterFind = { copy.start += 60_000 }
        val removed = rig.writer.remove(id)
        assertEquals(CalendarResult.Removed(0, 0), removed)
        assertEquals(listOf(copy.id), rig.port.events.map { it.id })
    }
}
