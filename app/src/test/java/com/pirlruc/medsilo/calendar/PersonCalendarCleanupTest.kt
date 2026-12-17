package com.pirlruc.medsilo.calendar

import android.database.sqlite.SQLiteException
import com.pirlruc.medsilo.data.local.CalendarLinkMapper
import com.pirlruc.medsilo.domain.appointment.CalendarLink
import com.pirlruc.medsilo.domain.appointment.EventHash
import com.pirlruc.medsilo.domain.appointment.LinkState
import com.pirlruc.medsilo.domain.appointment.WrittenValues
import com.pirlruc.medsilo.runIgnoringFailure
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The person cleanup against a fake host, reader and port. Synthetic data only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = android.app.Application::class)
class PersonCalendarCleanupTest {
    private val port = FakeCalendarPort()
    private val file = File.createTempFile("person", ".db").apply { writeBytes(byteArrayOf(1)) }
    private val job = Job()
    private val keyUsed = mutableListOf<ByteArray>()
    private var readers = 0
    private var portCallsAtRead = -1
    private var links: PersonLinks? = PersonLinks(true, emptyList())
    private var ready = true
    private var intact = true
    private var key: ByteArray? = byteArrayOf(9, 9, 9)
    private var writer: CalendarWriter? = null
    private var granted = true
    private var timeout = 10_000L
    private var hookAt: suspend (String) -> Unit = {}
    private var keyCopy: ByteArray? = null
    private var retired: List<Job> = emptyList()

    @After
    fun tidy() {
        job.cancel()
        file.delete()
    }

    private val host = object : CleanupHost {
        override fun ready(id: String) = ready

        override fun scope() = CoroutineScope(job + Dispatchers.IO)

        override fun retiredJobs(id: String): List<Job> = retired

        override fun openWriter(id: String) = writer

        override fun databaseFile(id: String) = file

        override fun recordsIntact(id: String) = intact

        override fun personKeyCopy(id: String): ByteArray? = key?.copyOf()?.also { keyCopy = it }
    }

    private val reader = PersonDatabaseReader { f, k ->
        readers++
        keyUsed += k.copyOf()
        assertEquals(file, f)
        portCallsAtRead = port.calls.size
        links
    }

    private fun cleanup() = PersonCalendarCleanup(host, reader, port, { granted }, { point -> hookAt(point) }, timeout)

    private val values = WrittenValues(1, 10, 20, false, "UTC", EventHash.of("t", null, null))

    private fun link(id: String, state: LinkState = LinkState.LINKED, uid: String = "uid-$id", event: Long? = null) = CalendarLink(
        appointmentId = id, state = state, eventUid = uid, retiredUids = emptyList(), calendarId = 1,
        fingerprint = port.calendars.first().fingerprint, eventId = event, syncId = null, writtenRevision = null,
        written = values, consentedTextHash = null, notices = 0, changedAt = 0,
    )

    private fun event(uid: String, title: String = "t") = port.events.add(FakeCalendarPort.Event(50, 1, uid, start = 10, end = 20, zone = "UTC", title = title)).let { port.events.last() }

    @Test
    fun theLinkedEventAndItsExactCopyGoAndAnEditedCopyStays() = runBlocking<Unit> {
        val own = event("uid-a")
        val copy = port.copyOf(own)
        port.copyOf(own) { it.title = "edited" }
        links = PersonLinks(true, listOf(link("a", event = own.id)))
        val done = cleanup().run("p") as CleanupResult.Done
        assertEquals(CleanupReport(removed = 2, extraCopies = 1), done.report)
        assertEquals(listOf("edited"), port.events.map { it.title })
        assertTrue(copy.id != own.id)
    }

    @Test
    fun anEventOfAnotherAppIsNeverTouched() = runBlocking<Unit> {
        port.events.add(FakeCalendarPort.Event(7, 1, "someone-else", title = "t"))
        links = PersonLinks(true, listOf(link("a", event = 7, uid = "uid-a")))
        cleanup().run("p")
        assertEquals(1, port.events.size)
    }

    @Test
    fun aPendingInsertIsFoundByItsHiddenId() = runBlocking<Unit> {
        event("uid-a")
        port.copyOf(port.events.first()) { it.title = "edited" }
        links = PersonLinks(true, listOf(link("a", LinkState.PENDING_INSERT)))
        val done = cleanup().run("p") as CleanupResult.Done
        assertEquals(1, done.report.removed)
        assertEquals(1, done.report.extraCopies)
    }

    @Test
    fun theKeyIsZeroedAfterTheReaderAndBeforeTheFirstProviderCall() = runBlocking<Unit> {
        event("uid-a")
        links = PersonLinks(true, listOf(link("a", event = 50)))
        val captured = mutableListOf<ByteArray?>()
        val first = object : CalendarPort by port {
            override fun available(): Boolean {
                captured += keyCopy?.copyOf()
                return port.available()
            }
        }
        PersonCalendarCleanup(host, reader, first, { granted }).run("p")
        assertArrayEquals(byteArrayOf(9, 9, 9), keyUsed.single())
        assertArrayEquals(byteArrayOf(0, 0, 0), captured.single())
        assertEquals(0, portCallsAtRead)
    }

    @Test
    fun aMissingOrEmptyFileCreatesNothingAndReadsNothing() = runBlocking<Unit> {
        file.writeBytes(ByteArray(0))
        val empty = cleanup().run("p") as CleanupResult.Skipped
        assertEquals(SkipReason.NO_FILE, empty.reason)
        file.delete()
        assertEquals(SkipReason.NO_FILE, (cleanup().run("p") as CleanupResult.Skipped).reason)
        assertFalse(file.exists())
        assertEquals(0, readers)
    }

    @Test
    fun anUnsafeRecordsFolderIsNotOpened() = runBlocking<Unit> {
        intact = false
        assertEquals(SkipReason.NO_FILE, (cleanup().run("p") as CleanupResult.Skipped).reason)
        assertEquals(0, readers)
    }

    @Test
    fun anUnknownPersonOrAClosedKeyringIsNotReady() = runBlocking<Unit> {
        ready = false
        assertEquals(SkipReason.NOT_READY, (cleanup().run("p") as CleanupResult.Skipped).reason)
        assertEquals(0, readers)
    }

    @Test
    fun aMissingKeyOrAnUnreadableFileIsUnreadable() = runBlocking<Unit> {
        key = null
        assertEquals(SkipReason.UNREADABLE, (cleanup().run("p") as CleanupResult.Skipped).reason)
        key = byteArrayOf(1)
        links = null
        assertEquals(SkipReason.UNREADABLE, (cleanup().run("p") as CleanupResult.Skipped).reason)
        assertEquals(0, port.calls.size)
    }

    @Test
    fun noLinksMeansNoProviderCall() = runBlocking<Unit> {
        val done = cleanup().run("p") as CleanupResult.Done
        assertEquals(CleanupReport(), done.report)
        assertFalse(done.report.needsAttention)
        assertEquals(0, port.calls.size)
    }

    @Test
    fun directOffOrNoPermissionSkipsTheManagedLinksAndCountsHandedOffOnes() = runBlocking<Unit> {
        event("uid-a")
        links = PersonLinks(false, listOf(link("a", event = 50), link("b", LinkState.HANDED_OFF), link("c", LinkState.GONE)))
        val off = cleanup().run("p") as CleanupResult.Done
        assertEquals(CleanupReport(skipped = 1, handedOff = 1), off.report)
        assertTrue(off.report.needsAttention)
        links = PersonLinks(true, listOf(link("a", event = 50)))
        granted = false
        assertEquals(1, (cleanup().run("p") as CleanupResult.Done).report.skipped)
        granted = true
        port.present = false
        assertEquals(1, (cleanup().run("p") as CleanupResult.Done).report.skipped)
        port.present = true
        port.failWith = CalendarPortException.Kind.NO_PERMISSION
        assertEquals(1, (cleanup().run("p") as CleanupResult.Done).report.skipped)
        assertEquals(1, port.events.size)
    }

    @Test
    fun aProviderFailureCountsOnceAndTheNextLinkStillRuns() = runBlocking<Unit> {
        event("uid-a")
        port.events.add(FakeCalendarPort.Event(51, 1, "uid-b", start = 10, end = 20, zone = "UTC", title = "t"))
        links = PersonLinks(true, listOf(link("a", event = 50), link("b", event = 51)))
        var failures = 1
        val flaky = object : CalendarPort by port {
            override fun deleteOwn(eventId: Long, eventUid: String): Int {
                if (failures-- > 0) throw CalendarPortException(CalendarPortException.Kind.REFUSED)
                return port.deleteOwn(eventId, eventUid)
            }
        }
        val done = PersonCalendarCleanup(host, reader, flaky, { granted }).run("p") as CleanupResult.Done
        assertEquals(1, done.report.failed)
        assertEquals(1, done.report.removed)
    }

    @Test
    fun theOpenPersonsWriterIsQuiescedAndTheTokenResumes() = runBlocking<Unit> {
        val rig = WriterRig()
        try {
            writer = rig.writer
            val done = cleanup().run("p") as CleanupResult.Done
            val token = requireNotNull(done.quiesced)
            assertEquals(CalendarResult.Quiesced, rig.writer.reconcile("x"))
            token.resume()
            assertTrue(rig.writer.reconcile("x") !is CalendarResult.Quiesced)
        } finally {
            rig.close()
        }
    }

    @Test
    fun theSessionClosingGivesCancelledAndNeverDone() = runBlocking<Unit> {
        links = PersonLinks(true, listOf(link("a")))
        val reached = CompletableDeferred<Unit>()
        hookAt = { point ->
            if (point == CalendarPoints.CLEANUP_READ) {
                reached.complete(Unit)
                awaitCancellation()
            }
        }
        val result = async { cleanup().run("p") }
        reached.await()
        job.cancel()
        assertTrue(result.await() is CleanupResult.Cancelled)
    }

    @Test
    fun aCancelledCallerResumesTheTokenAndPassesTheCancellationOn() = runBlocking<Unit> {
        val rig = WriterRig()
        try {
            writer = rig.writer
            links = PersonLinks(true, listOf(link("a")))
            val reached = CompletableDeferred<Unit>()
            hookAt = { point ->
                if (point == CalendarPoints.CLEANUP_READ) {
                    reached.complete(Unit)
                    awaitCancellation()
                }
            }
            val caller = launch { cleanup().run("p") }
            reached.await()
            caller.cancel()
            caller.join()
            assertTrue(caller.isCancelled)
            assertTrue(rig.writer.reconcile("x") !is CalendarResult.Quiesced)
        } finally {
            rig.close()
        }
    }

    @Test
    fun theTimeoutReportsWhatWasDone() = runBlocking<Unit> {
        timeout = 50
        links = PersonLinks(true, listOf(link("a")))
        hookAt = { point -> if (point == CalendarPoints.CLEANUP_READ) awaitCancellation() }
        val result = cleanup().run("p")
        assertTrue(result is CleanupResult.TimedOut)
        val report = (result as CleanupResult.TimedOut).report
        assertEquals(CleanupReport(notReached = 1), report)
        assertTrue(report.needsAttention)
    }

    @Test
    fun aProviderDatabaseErrorCountsAsFailedAndTheNextLinkStillRuns() = runBlocking<Unit> {
        event("uid-a")
        port.events.add(FakeCalendarPort.Event(51, 1, "uid-b", start = 10, end = 20, zone = "UTC", title = "t"))
        links = PersonLinks(true, listOf(link("a", event = 50), link("b", event = 51)))
        var failures = 1
        val broken = object : CalendarPort by port {
            override fun deleteOwn(eventId: Long, eventUid: String): Int {
                if (failures-- > 0) throw SQLiteException("disk I/O error")
                return port.deleteOwn(eventId, eventUid)
            }
        }
        val done = PersonCalendarCleanup(host, reader, broken, { granted }).run("p") as CleanupResult.Done
        assertEquals(1, done.report.failed)
        assertEquals(1, done.report.removed)
    }

    @Test
    fun aThrowFromTheReaderGivesFailedSoTheDeleteCanGoOnAndTheWriterIsHeld() = runBlocking<Unit> {
        val rig = WriterRig()
        try {
            writer = rig.writer
            val throwing = PersonDatabaseReader { _, _ -> throw SQLiteException("disk I/O error") }
            val result = PersonCalendarCleanup(host, throwing, port, { granted }).run("p") as CleanupResult.Failed
            assertEquals(CleanupReport(failed = 1), result.report)
            assertTrue(result.report.needsAttention)
            result.quiesced?.resume()
            assertTrue(rig.writer.reconcile("x") !is CalendarResult.Quiesced)
        } finally {
            rig.close()
        }
    }

    @Test
    fun aLinkWhoseCalendarIdNowBelongsToAnotherCalendarMakesNoSyncIdCall() = runBlocking<Unit> {
        val own = event("uid-a")
        own.syncId = "sync-1"
        port.calendars[0] = CalendarInfo(1, "LOCAL", "other", "other", "other-name", "Other")
        links = PersonLinks(true, listOf(link("a", event = 999).copy(syncId = "sync-1", fingerprint = FakeCalendarPort.synthetic(1).fingerprint)))
        val done = cleanup().run("p") as CleanupResult.Done
        assertEquals(emptyList<String>(), port.calls.filter { it in listOf("deleteBySyncId", "updateBySyncId", "findBySyncId") })
        assertTrue(port.calls.contains("calendarFingerprint"))
        assertEquals(0, done.report.failed)
    }

    @Test
    fun theCleanupWaitsForTheCancelledSessionsOfThatPersonBeforeItTouchesAnything() = runBlocking<Unit> {
        timeout = 100
        val stuck = Job()
        retired = listOf(stuck)
        links = PersonLinks(true, listOf(link("a")))
        val result = cleanup().run("p")
        assertTrue(result is CleanupResult.TimedOut)
        assertEquals(0, readers)
        assertEquals(0, port.calls.size)
        val report = (result as CleanupResult.TimedOut).report
        assertTrue(report.unchecked)
        assertTrue(report.needsAttention)
        stuck.cancel()
    }

    /** Reads the links straight from the rig's Room file with the production SQL, instead of a SQLCipher open. */
    private fun rigReader(rig: WriterRig) = PersonDatabaseReader { _, _ ->
        readers++
        LinkQueries.read { sql -> rig.database.openHelper.readableDatabase.query(sql) }
    }

    /** Two LINKED adds, then a third held at AFTER_PENDING until [gate] completes; returns the held add. */
    private suspend fun heldThirdAdd(rig: WriterRig, gate: CompletableDeferred<Unit>): Deferred<CalendarResult> {
        rig.enable()
        val a = rig.create()
        val b = rig.create(rig.draft(rig.timed(660)))
        assertEquals(CalendarResult.Done, rig.add(a))
        assertEquals(CalendarResult.Done, rig.add(b))
        val c = rig.create(rig.draft(rig.timed(720)))
        val reached = CompletableDeferred<Unit>()
        rig.atPoint = {
            if (it == CalendarPoints.AFTER_PENDING) {
                reached.complete(Unit)
                gate.await()
            }
        }
        val held = CoroutineScope(Dispatchers.IO).async { rig.add(c) }
        reached.await()
        return held
    }

    @Test
    fun aWriterHeldPastTheTimeoutGivesAnUncheckedReport() = runBlocking<Unit> {
        val rig = WriterRig()
        val gate = CompletableDeferred<Unit>()
        try {
            val held = heldThirdAdd(rig, gate)
            writer = rig.writer
            timeout = 200
            val result = PersonCalendarCleanup(host, rigReader(rig), rig.port, { true }, { point -> hookAt(point) }, timeout).run("p")
            val timedOut = result as CleanupResult.TimedOut
            assertTrue(timedOut.report.unchecked)
            assertTrue(timedOut.report.needsAttention)
            assertEquals(0, readers)
            assertEquals(null, timedOut.quiesced)
            assertEquals(2, rig.port.events.size)
            gate.complete(Unit)
            held.await()
        } finally {
            gate.complete(Unit)
            rig.close()
        }
    }

    @Test
    fun aWriterThatFinishesWithinTheTimeoutIsWaitedForAndEveryEventGoes() = runBlocking<Unit> {
        val rig = WriterRig()
        val gate = CompletableDeferred<Unit>()
        try {
            val held = heldThirdAdd(rig, gate)
            writer = rig.writer
            val release = launch(Dispatchers.IO) {
                delay(300)
                gate.complete(Unit)
            }
            val result = PersonCalendarCleanup(host, rigReader(rig), rig.port, { true }, { point -> hookAt(point) }, 10_000).run("p")
            val done = result as CleanupResult.Done
            assertEquals(3, done.report.removed)
            assertEquals(0, rig.port.events.size)
            held.await()
            release.join()
            done.quiesced?.resume()
        } finally {
            gate.complete(Unit)
            rig.close()
        }
    }

    @Test
    fun aTimeoutHalfwayCountsTheLinksNotReached() = runBlocking<Unit> {
        timeout = 300
        val ids = listOf(50L, 51L, 52L)
        ids.forEach { port.events.add(FakeCalendarPort.Event(it, 1, "uid-$it", start = 10, end = 20, zone = "UTC", title = "t")) }
        links = PersonLinks(true, ids.map { link("l$it", event = it, uid = "uid-$it") })
        val release = CountDownLatch(1)
        var calls = 0
        val slow = object : CalendarPort by port {
            override fun deleteOwn(eventId: Long, eventUid: String): Int {
                // A real blocking call, which a coroutine cancellation cannot interrupt (a provider IPC).
                if (++calls == 2) release.await(5, TimeUnit.SECONDS)
                return port.deleteOwn(eventId, eventUid)
            }
        }
        try {
            val result = PersonCalendarCleanup(host, reader, slow, { granted }, CalendarHook.NONE, timeout).run("p")
            val timedOut = result as CleanupResult.TimedOut
            assertEquals(1, timedOut.report.removed)
            assertEquals(2, timedOut.report.notReached)
            assertTrue(timedOut.report.needsAttention)
        } finally {
            release.countDown()
        }
    }

    @Test
    fun anEventThatTwoInterruptionsAndATimeOnlyEditLeftBehindIsRemoved() = runBlocking<Unit> {
        val rig = WriterRig()
        try {
            rig.enable()
            val id = rig.create()
            rig.atPoint = { if (it == CalendarPoints.AFTER_PENDING) throw Crash() }
            runIgnoringFailure { rig.add(id) }
            rig.retime(id, 720)
            rig.atPoint = { if (it == CalendarPoints.AFTER_INSERT) throw Crash() }
            runIgnoringFailure { rig.writer.reconcile(id) }
            assertEquals(1, rig.port.events.size)
            val stored = CalendarLinkMapper.toDomain(checkNotNull(rig.link(id)))
            links = PersonLinks(true, listOf(checkNotNull(stored)))
            val done = PersonCalendarCleanup(host, reader, rig.port, { true }).run("p") as CleanupResult.Done
            assertEquals(1, done.report.removed)
            assertEquals(0, rig.port.events.size)
        } finally {
            rig.close()
        }
    }

    @Test
    fun removedCountsOnlyRowsConfirmedGoneAndTheRestIsWaiting() = runBlocking<Unit> {
        port.softDeleteSynced = true
        val waiting = event("uid-w")
        waiting.syncId = "s1"
        val gone = FakeCalendarPort.Event(61, 1, "uid-g", start = 10, end = 20, zone = "UTC", title = "t")
        port.events.add(gone)
        links = PersonLinks(true, listOf(link("w", event = waiting.id), link("g", event = gone.id, uid = "uid-g")))
        val done = cleanup().run("p") as CleanupResult.Done
        assertEquals(1, done.report.waiting)
        assertEquals(1, done.report.removed)
        assertEquals(0, done.report.stillThere)
        assertTrue(done.report.needsAttention)
    }

    @Test
    fun anEventThatCameBackIsStillThereAndLeftoversAreCleanedToo() = runBlocking<Unit> {
        val own = event("uid-a")
        own.syncId = "s"
        val stubborn = object : CalendarPort by port {
            override fun deleteOwn(eventId: Long, eventUid: String): Int = 0

            override fun deleteExact(meta: com.pirlruc.medsilo.domain.appointment.EventMeta): Int = 0
        }
        links = PersonLinks(true, listOf(link("", LinkState.STILL_IN_CALENDAR, uid = "uid-a", event = own.id)))
        val done = PersonCalendarCleanup(host, reader, stubborn, { granted }, { }, timeout).run("p") as CleanupResult.Done
        assertEquals(1, done.report.stillThere)
        assertEquals(0, done.report.removed)
        assertTrue(done.report.needsAttention)
    }

    private fun deleteCalls() = port.calls.count { it.startsWith("delete") }

    @Test
    fun aStillInCalendarLinkIsOnlyProbedAndReportedStillThere() = runBlocking<Unit> {
        val own = event("uid-a")
        links = PersonLinks(true, listOf(link("", LinkState.STILL_IN_CALENDAR, uid = "uid-a", event = own.id)))
        val done = cleanup().run("p") as CleanupResult.Done
        assertEquals(0, deleteCalls())
        assertEquals(1, done.report.stillThere)
        assertEquals(0, done.report.waiting)
        assertEquals(0, done.report.removed)
        assertEquals(listOf(own), port.events.filter { !it.deleted })
    }

    @Test
    fun aRowEditedAfterItCameBackIsNeverDeletedByCleanup() = runBlocking<Unit> {
        val own = event("uid-a", title = "Edited in the calendar app")
        own.syncId = "s"
        links = PersonLinks(true, listOf(link("", LinkState.STILL_IN_CALENDAR, uid = "uid-a", event = own.id)))
        val done = cleanup().run("p") as CleanupResult.Done
        assertEquals(0, deleteCalls())
        assertEquals(1, done.report.stillThere)
        assertTrue(own in port.events && !own.deleted)
    }

    @Test
    fun aStillInCalendarLinkWhoseRowIsGoneCountsRemovedWithoutADelete() = runBlocking<Unit> {
        links = PersonLinks(true, listOf(link("", LinkState.STILL_IN_CALENDAR, uid = "uid-a", event = 99)))
        val done = cleanup().run("p") as CleanupResult.Done
        assertEquals(0, deleteCalls())
        assertEquals(1, done.report.removed)
        assertEquals(0, done.report.stillThere)
    }

    @Test
    fun aStillInCalendarLinkWhoseRowIsSoftDeletedIsWaitingWithoutADelete() = runBlocking<Unit> {
        val own = event("uid-a")
        own.syncId = "s"
        own.deleted = true
        links = PersonLinks(true, listOf(link("", LinkState.STILL_IN_CALENDAR, uid = "uid-a", event = own.id)))
        val done = cleanup().run("p") as CleanupResult.Done
        assertEquals(0, deleteCalls())
        assertEquals(1, done.report.waiting)
    }
}
