package com.pirlruc.medsilo.calendar

import android.database.sqlite.SQLiteException
import com.pirlruc.medsilo.data.local.CalendarLinkMapper
import com.pirlruc.medsilo.domain.appointment.CalendarLink
import com.pirlruc.medsilo.domain.appointment.EventHash
import com.pirlruc.medsilo.domain.appointment.LinkState
import com.pirlruc.medsilo.domain.appointment.WrittenValues
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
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
        assertEquals(CleanupReport(), (result as CleanupResult.TimedOut).report)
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
        stuck.cancel()
    }

    @Test
    fun anEventThatTwoInterruptionsAndATimeOnlyEditLeftBehindIsRemoved() = runBlocking<Unit> {
        val rig = WriterRig()
        try {
            rig.enable()
            val id = rig.create()
            rig.atPoint = { if (it == CalendarPoints.AFTER_PENDING) throw Crash() }
            runCatching { rig.add(id) }
            rig.retime(id, 720)
            rig.atPoint = { if (it == CalendarPoints.AFTER_INSERT) throw Crash() }
            runCatching { rig.writer.reconcile(id) }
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
}
