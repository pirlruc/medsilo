package com.pirlruc.medsilo.calendar

import android.app.Application
import com.pirlruc.medsilo.domain.appointment.LinkState
import com.pirlruc.medsilo.runIgnoringFailure
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * One operation at a time per session. The tests hold the writer at a point with a latch, start the competing call, and
 * give a writer without the mutex a second to finish it; a writer with the mutex keeps it waiting.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class CalendarWriterConcurrencyTest {
    private lateinit var rig: WriterRig

    @Before
    fun open() {
        rig = WriterRig()
    }

    @After
    fun close() = rig.close()

    private class Hold(private val at: String) {
        val reached = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()

        suspend fun hit(point: String) {
            if (point == at) {
                reached.complete(Unit)
                release.await()
            }
        }
    }

    /** Waits up to a second for [block] and says whether it finished: a call blocked on the mutex does not. */
    private suspend fun <T> finishesQuickly(block: suspend () -> T): Boolean = withTimeoutOrNull(1_000) { block() } != null

    @Test
    fun aReconcileCannotInsertWhileAnAddIsBetweenItsPendingLinkAndItsInsert(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        val hold = Hold(CalendarPoints.AFTER_PENDING)
        rig.atPoint = hold::hit
        val add = async(Dispatchers.Default) { rig.add(id) }
        hold.reached.await()
        val reconcile = async(Dispatchers.Default) { rig.writer.reconcile(id) }
        finishesQuickly { reconcile.await() }
        hold.release.complete(Unit)
        add.await()
        reconcile.await()
        assertEquals(1, rig.port.events.size)
        assertEquals(1, rig.port.count("insert"))
        assertEquals(LinkState.LINKED, rig.state(id))
    }

    @Test
    fun aSecondReconcileOfARowThatIsAlreadyQueuedDoesNothing(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        rig.atPoint = { if (it == CalendarPoints.AFTER_PENDING) throw Crash() }
        runIgnoringFailure { rig.add(id) }
        val hold = Hold(CalendarPoints.AFTER_PENDING)
        rig.atPoint = hold::hit
        val first = async(Dispatchers.Default) { rig.writer.reconcile(id) }
        hold.reached.await()
        assertEquals(CalendarResult.Busy, rig.writer.reconcile(id))
        hold.release.complete(Unit)
        assertEquals(CalendarResult.Done, first.await())
        assertEquals(1, rig.port.events.size)
    }

    @Test
    fun aDeleteWaitsForAnAddInFlightThenRemovesItsEventAndBothRows(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        val hold = Hold(CalendarPoints.AFTER_INSERT)
        rig.atPoint = hold::hit
        val add = async(Dispatchers.Default) { rig.add(id) }
        hold.reached.await()
        val delete = async(Dispatchers.Default) { rig.writer.forgetAndDelete(id) }
        finishesQuickly { delete.await() }
        hold.release.complete(Unit)
        add.await()
        assertEquals(CalendarResult.Deleted(0), delete.await())
        assertEquals(0, rig.port.events.size)
        assertNull(rig.link(id))
        assertNull(rig.database.appointmentDao().find(id))
    }

    @Test
    fun quiesceWaitsForTheOperationInFlightAndThenRefusesWorkUntilResumed(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        val hold = Hold(CalendarPoints.AFTER_INSERT)
        rig.atPoint = hold::hit
        val add = async(Dispatchers.Default) { rig.add(id) }
        hold.reached.await()
        val quiesce = async(Dispatchers.Default) { rig.writer.quiesce() }
        val early = withTimeoutOrNull(1_000) { quiesce.await() }
        assertNull(early)
        hold.release.complete(Unit)
        add.await()
        val token = quiesce.await()
        assertEquals(CalendarResult.Quiesced, rig.writer.reconcile(id))
        assertEquals(CalendarResult.Quiesced, rig.add(id))
        assertEquals(CalendarResult.Quiesced, rig.writer.forgetAndDelete(id))
        assertEquals(1, rig.port.events.size)
        token.resume()
        token.resume()
        assertEquals(CalendarResult.Done, rig.writer.reconcile(id))
        assertNotNull(rig.link(id))
    }

    @Test
    fun aDeleteOfAnAppointmentWithNoLinkOrAHandOffNeedsNoProvider(): Unit = runBlocking {
        val plain = rig.create()
        assertEquals(CalendarResult.Deleted(0), rig.writer.forgetAndDelete(plain))
        assertEquals(CalendarResult.NotFound, rig.writer.forgetAndDelete(plain))
        val handed = rig.create()
        rig.writer.markHandedOff(handed, rig.hashOf(handed))
        assertEquals(CalendarResult.Deleted(0), rig.writer.forgetAndDelete(handed))
        assertEquals(0, rig.port.calls.size)
    }

    @Test
    fun aDeleteThatCannotReachTheCalendarDeletesNothingUnlessToldTo(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        rig.add(id)
        rig.granted = false
        assertEquals(CalendarResult.NotReady(com.pirlruc.medsilo.domain.appointment.DirectGate.ACCESS_OFF), rig.writer.forgetAndDelete(id))
        assertNotNull(rig.database.appointmentDao().find(id))
        assertEquals(1, rig.port.events.size)
        assertEquals(CalendarResult.Deleted(0), rig.writer.forgetAndDelete(id, anyway = true))
        assertEquals(1, rig.port.events.size)
        assertNull(rig.database.appointmentDao().find(id))
    }

    @Test
    fun aDeleteWhoseProviderCallFailsKeepsTheRowsAndTheRemovalPending(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        rig.add(id)
        rig.atPoint = { if (it == CalendarPoints.BEFORE_DELETE) rig.port.failWith = CalendarPortException.Kind.NO_PERMISSION }
        assertEquals(CalendarResult.Removed(0, 1), rig.writer.forgetAndDelete(id))
        assertEquals(LinkState.PENDING_DELETE, rig.state(id))
        assertNotNull(rig.database.appointmentDao().find(id))
    }

    @Test
    fun aDeleteReportsTheCopiesItLeft(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        rig.add(id)
        rig.port.copyOf(rig.port.events.single()) { it.title = "Edited by another app" }
        assertEquals(CalendarResult.Deleted(1), rig.writer.forgetAndDelete(id))
        assertEquals(1, rig.port.events.size)
    }

    @Test
    fun aProviderFailureInsideAnOperationIsAResultNotAThrow(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        rig.add(id)
        rig.atPoint = { if (it == CalendarPoints.AFTER_UPDATE) rig.port.failWith = CalendarPortException.Kind.NO_PERMISSION }
        rig.retime(id, 700)
        assertEquals(CalendarResult.Failed(CalendarPortException.Kind.NO_PERMISSION), rig.writer.onSaved(id))
    }
}
