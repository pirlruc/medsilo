package com.pirlruc.medsilo.ui.appointments

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.pirlruc.medsilo.calendar.CalendarPoints
import com.pirlruc.medsilo.calendar.CalendarPortException
import com.pirlruc.medsilo.calendar.Crash
import com.pirlruc.medsilo.calendar.WriterRig
import com.pirlruc.medsilo.data.Vault
import com.pirlruc.medsilo.domain.appointment.CalendarBadge
import com.pirlruc.medsilo.domain.appointment.CalendarSection
import com.pirlruc.medsilo.domain.appointment.DirectGate
import com.pirlruc.medsilo.domain.appointment.EventShare
import com.pirlruc.medsilo.domain.appointment.LinkState
import com.pirlruc.medsilo.domain.export.ics.IcsWriter
import com.pirlruc.medsilo.export.ExportFiles
import com.pirlruc.medsilo.export.IcsExport
import com.pirlruc.medsilo.runIgnoringFailure
import com.pirlruc.medsilo.ui.records.resetFileProviderRoots
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** [WriterCalendar] over a real [com.pirlruc.medsilo.calendar.CalendarWriter], an in-memory database and a fake provider. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class WriterCalendarTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val context: Application = ApplicationProvider.getApplicationContext()
    private lateinit var rig: WriterRig
    private lateinit var calendar: WriterCalendar

    @Before
    fun open() {
        resetFileProviderRoots()
        rig = WriterRig()
        calendar = calendarOver(ExportFiles(context, File(context.cacheDir, "export")))
    }

    @After
    fun close() = rig.close()

    private fun calendarOver(files: ExportFiles) = WriterCalendar(
        rig.repo,
        rig.writer,
        rig.port,
        { rig.labels },
        IcsExport(files, IcsWriter { 1_800_000_000_000L }),
        CoroutineScope(rig.job + Dispatchers.IO),
        rig.vault,
        Dispatchers.Unconfined,
    )

    @Test
    fun theSettingAndTheOwnedCalendarsReadThroughTheWriter(): Unit = runBlocking {
        assertEquals(CalendarSettingView(), calendar.observeSetting().first())
        assertEquals(rig.labels, calendar.labels())
        assertEquals(CalendarOutcome.Done, calendar.setDirectEnabled(true))
        assertEquals(listOf(1L, 2L), calendar.ownedCalendars().map { it.id })
        assertTrue(calendar.ownedCalendars().all { it.onPhoneOnly })
        assertEquals(CalendarOutcome.NotFound, calendar.chooseCalendar(99))
        assertEquals(CalendarOutcome.Done, calendar.chooseCalendar(2))
        val setting = calendar.observeSetting().first()
        assertEquals(2L, setting.calendarId)
        assertEquals("Synthetic 2", setting.displayName)
        assertEquals("synthetic2", setting.accountName)
        assertTrue(setting.directEnabled)
        assertTrue(setting.onPhoneOnly)
        assertEquals(rig.port.calendars[1].fingerprint, setting.fingerprint)
    }

    @Test
    fun theProviderIsAvailableOnlyWhenItAnswersYes(): Unit = runBlocking {
        assertTrue(calendar.providerAvailable())
        rig.port.present = false
        assertFalse(calendar.providerAvailable())
        rig.port.present = true
        rig.port.failWith = CalendarPortException.Kind.NO_PERMISSION
        assertFalse(calendar.providerAvailable())
    }

    @Test
    fun eachWriteIsOneWriterCallAndItsResultReadsAsAnOutcome(): Unit = runBlocking {
        val id = rig.create()
        assertEquals(CalendarOutcome.NotReady(DirectGate.DIRECT_OFF), calendar.add(id, rig.hashOf(id)))
        rig.enable()
        assertEquals(CalendarSection.Kind.NOT_ADDED, calendar.observeSection(id).first()?.kind)
        assertEquals(CalendarOutcome.Done, calendar.add(id, rig.hashOf(id)))
        assertEquals(CalendarSection.Kind.LINKED, calendar.observeSection(id).first()?.kind)
        assertEquals(CalendarOutcome.Done, calendar.reconcile(id))
        rig.retime(id, 700)
        assertEquals(CalendarOutcome.Done, calendar.onSaved(id))
        rig.reshare(id, EventShare(reason = true))
        assertEquals(CalendarOutcome.NeedsConfirmation, calendar.onSaved(id))
        assertEquals(CalendarOutcome.Done, calendar.confirmUpdate(id, rig.hashOf(id)))
        assertEquals("Synthetic check-up", rig.port.events.single().title)
        assertEquals(CalendarOutcome.Removed(0, 0), calendar.remove(id))
        assertTrue(rig.port.events.isEmpty())
        assertEquals(CalendarOutcome.NotFound, calendar.remove("missing"))
    }

    @Test
    fun aPendingTextIsRemovedThenAddedAgainAndAFailedRemovalStops(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        assertEquals(CalendarOutcome.Done, calendar.confirmPending(id, rig.hashOf(id)))
        assertEquals(1, rig.port.events.size)
        assertEquals(CalendarOutcome.Done, calendar.confirmPending(id, rig.hashOf(id)))
        assertEquals(1, rig.port.events.size)
        rig.port.failWith = CalendarPortException.Kind.FAILED
        val inserts = rig.port.count("insert")
        assertFalse(calendar.confirmPending(id, rig.hashOf(id)) == CalendarOutcome.Done)
        assertEquals(inserts, rig.port.count("insert"))
    }

    @Test
    fun removeAllRemovesEveryEventAndCountsWhatCouldNotBe(): Unit = runBlocking {
        assertEquals(RemoveAllReport(0, 0, 0, 0), calendar.removeAll())
        rig.enable()
        val first = rig.create()
        val second = rig.create()
        rig.create()
        calendar.add(first, rig.hashOf(first))
        calendar.add(second, rig.hashOf(second))
        assertEquals(2, rig.port.events.size)
        val report = calendar.removeAll()
        assertEquals(2, report.removed)
        assertFalse(report.hasProblems)
        assertTrue(rig.port.events.isEmpty())

        calendar.add(first, rig.hashOf(first))
        rig.port.failWith = CalendarPortException.Kind.FAILED
        assertTrue(calendar.removeAll().hasProblems)
        rig.port.failWith = null
        rig.granted = false
        assertEquals(1, calendar.removeAll().notReady)
    }

    @Test
    fun anIcsFileIsMadeOnlyForAPlannedAppointmentAndAFailedWriteLeavesNothing(): Unit = runBlocking {
        val id = rig.create()
        val export = (calendar.exportIcs(id, rig.hashOf(id)) as ShareResult.Made).export
        assertTrue(export.file.readText().contains("BEGIN:VEVENT"))
        assertFalse(export.file.readText().contains("VALARM"))
        assertEquals(ShareResult.Failed, calendar.exportIcs("missing", "any"))
        val hash = rig.hashOf(id)
        val current = rig.repo.observe(id).first()!!
        rig.repo.cancel(id, current.revision)
        assertEquals(ShareResult.Failed, calendar.exportIcs(id, hash))

        val blocker = folder.newFile("not-a-folder")
        val broken = calendarOver(ExportFiles(context, File(blocker, "export")))
        val other = rig.create()
        assertEquals(ShareResult.Failed, broken.exportIcs(other, rig.hashOf(other)))
    }

    @Test
    fun theShareFileIsMadeOnlyForTheTextThePersonRead(): Unit = runBlocking {
        val id = rig.create()
        val shown = rig.hashOf(id)
        // The text changes (or the device language does) while the warning is open.
        rig.reshare(id, EventShare(reason = true))
        assertEquals(ShareResult.TextChanged, calendar.exportIcs(id, shown))
        assertFalse(File(context.cacheDir, "export").walkTopDown().any { it.isFile })
        assertTrue(calendar.exportIcs(id, rig.hashOf(id)) is ShareResult.Made)
    }

    @Test
    fun anExportThatIsCancelledWithTheVaultLeavesNoFile(): Unit = runBlocking {
        val id = rig.create()
        val session = Job()
        val sessionScope = CoroutineScope(session + Dispatchers.IO)
        val ending = WriterCalendar(
            rig.repo,
            rig.writer,
            rig.port,
            { rig.labels },
            IcsExport(ExportFiles(context, File(context.cacheDir, "export")), IcsWriter { 1_800_000_000_000L }),
            sessionScope,
            Vault(sessionScope),
            Dispatchers.Unconfined,
        )
        val hash = rig.hashOf(id)
        session.cancel()
        // Inside the vault the call is cancelled with it; it neither returns a file nor leaves one behind.
        assertThrows(CancellationException::class.java) { runBlocking { ending.exportIcs(id, hash) } }
        assertFalse(File(context.cacheDir, "export").walkTopDown().any { it.isFile })
    }

    // The detail's "Not added: confirm the calendar text" (a PENDING_INSERT whose text changed before it was inserted)

    /** An add that died at [point], then a change of the shared text: the detail shows "Not added: confirm the calendar text". */
    private suspend fun confirmTextAfterCrashAt(point: String): String {
        rig.enable()
        val id = rig.create()
        rig.atPoint = { if (it == point) throw Crash() }
        runIgnoringFailure { calendar.add(id, rig.hashOf(id)) }
        rig.atPoint = {}
        assertEquals(LinkState.PENDING_INSERT, rig.state(id))
        rig.reshare(id, EventShare(reason = true))
        assertEquals(CalendarOutcome.NeedsConfirmation, calendar.reconcile(id))
        assertEquals(CalendarSection.Kind.CONFIRM_TEXT, calendar.observeSection(id).first()?.kind)
        return id
    }

    @Test
    fun confirmingTheCalendarTextRemovesTheOrphanAndAddsOnceWithTheAcceptedText(): Unit = runBlocking {
        val id = confirmTextAfterCrashAt(CalendarPoints.AFTER_INSERT)
        assertEquals(listOf("Appointment"), rig.port.events.map { it.title })
        assertEquals(CalendarOutcome.Done, calendar.confirmPending(id, rig.hashOf(id)))
        assertEquals(listOf("Synthetic check-up"), rig.port.events.map { it.title })
        assertEquals(LinkState.LINKED, rig.state(id))
    }

    @Test
    fun confirmingTheCalendarTextSaysSoWhenAnEditedCopyWasLeft(): Unit = runBlocking {
        val id = confirmTextAfterCrashAt(CalendarPoints.AFTER_INSERT)
        rig.port.events.single().title = "Edited in the calendar app"
        assertEquals(CalendarOutcome.Removed(1, 0), calendar.confirmPending(id, rig.hashOf(id)))
        assertEquals(listOf("Edited in the calendar app", "Synthetic check-up"), rig.port.events.map { it.title })
    }

    @Test
    fun aPartlyFailedRemovalStopsTheConfirmationBeforeTheAdd(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        calendar.add(id, rig.hashOf(id))
        rig.port.afterFind = { throw CalendarPortException(CalendarPortException.Kind.FAILED) }
        val inserts = rig.port.count("insert")
        assertEquals(CalendarOutcome.Removed(0, 1), calendar.confirmPending(id, rig.hashOf(id)))
        assertEquals(inserts, rig.port.count("insert"))
    }

    @Test
    fun anAddWaitingForConfirmationIsNotBadgedInCalendar(): Unit = runBlocking {
        val id = confirmTextAfterCrashAt(CalendarPoints.AFTER_PENDING)
        assertEquals(0, rig.port.events.size)
        assertNull(calendar.observeBadges().first()[id])
    }

    @Test
    fun aPendingAddWithTheConsentedTextIsStillBadgedInCalendar(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        rig.atPoint = { if (it == CalendarPoints.AFTER_PENDING) throw Crash() }
        runIgnoringFailure { calendar.add(id, rig.hashOf(id)) }
        rig.atPoint = {}
        assertEquals(CalendarBadge.IN_CALENDAR, calendar.observeBadges().first()[id])
    }

    @Test
    fun anOpenDetailShowsTheClosedGateOnceItsReconcileFindsTheCalendarChanged(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        calendar.add(id, rig.hashOf(id))
        val seen = Channel<CalendarSection?>(Channel.UNLIMITED)
        val watch = launch(Dispatchers.Default) { calendar.observeSection(id).collect { seen.send(it) } }
        withTimeout(WAIT_MS) { seen.receive() }
        // Calendar Storage renumbered: id 1 is now another calendar. No Room row changes, so only the provider facts move.
        rig.port.calendars[0] = rig.port.calendars[0].copy(name = "someone-else")
        assertEquals(CalendarOutcome.NotReady(DirectGate.CALENDAR_CHANGED), calendar.reconcile(id))
        val last = withTimeout(WAIT_MS) {
            var kind: CalendarSection.Kind?
            do {
                kind = seen.receive()?.kind
            } while (kind != CalendarSection.Kind.CHOOSE_CALENDAR)
            kind
        }
        watch.cancel()
        assertEquals(CalendarSection.Kind.CHOOSE_CALENDAR, last)
    }

    @Test
    fun removeAllNamesUpdatesOffAsTheCauseAndNotAnUnreachableCalendar(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        calendar.add(id, rig.hashOf(id))
        calendar.setDirectEnabled(false)
        assertEquals(RemoveAllReport(0, 0, 0, 0, updatesOff = 1), calendar.removeAll())
        assertEquals(1, rig.port.events.size)
        calendar.setDirectEnabled(true)
        rig.granted = false
        assertEquals(RemoveAllReport(0, 0, 0, 1), calendar.removeAll())
    }

    /** Holds the writer at [at] until released, so a test can open the list while the detail is mid-reconcile. */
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

    /** An add that died after its pending link committed: the row a list-open or detail-open reconcile must finish. */
    private suspend fun pendingInsert(): String {
        val id = rig.create()
        rig.atPoint = { if (it == CalendarPoints.AFTER_PENDING) throw Crash() }
        runIgnoringFailure { calendar.add(id, rig.hashOf(id)) }
        rig.atPoint = {}
        assertEquals(LinkState.PENDING_INSERT, rig.state(id))
        return id
    }

    @Test
    fun theListBadgesReadTheStoredLinksOnly(): Unit = runBlocking {
        assertEquals(emptyMap<String, CalendarBadge>(), calendar.observeBadges().first())
        rig.enable()
        val linked = rig.create()
        calendar.add(linked, rig.hashOf(linked))
        val handed = rig.create()
        calendar.markHandedOff(handed, rig.hashOf(handed))
        rig.create()
        val calls = rig.port.calls.size
        assertEquals(
            mapOf(linked to CalendarBadge.IN_CALENDAR, handed to CalendarBadge.OPENED_IN_CALENDAR_APP),
            calendar.observeBadges().first(),
        )
        assertEquals(calls, rig.port.calls.size)
    }

    @Test
    fun theListOpenReconcilesOnlyInDirectModeAndOnlyRowsWithAnEvent(): Unit = runBlocking {
        rig.enable()
        val pending = pendingInsert()
        val handed = rig.create()
        calendar.markHandedOff(handed, rig.hashOf(handed))
        rig.granted = false
        val calls = rig.port.calls.size
        assertEquals(0, calendar.reconcileOpen())
        assertEquals(calls, rig.port.calls.size)
        assertEquals(LinkState.PENDING_INSERT, rig.state(pending))
        rig.granted = true
        assertEquals(1, calendar.reconcileOpen())
        assertEquals(LinkState.LINKED, rig.state(pending))
        assertEquals(1, rig.port.events.size)
        assertEquals(LinkState.HANDED_OFF, rig.state(handed))
    }

    @Test
    fun theListAndTheDetailOpeningAtOnceFinishAPendingInsertOnce(): Unit = runBlocking {
        rig.enable()
        val id = pendingInsert()
        // The detail opens first and is held inside its reconcile; the list opens meanwhile.
        val hold = Hold(CalendarPoints.AFTER_PENDING)
        rig.atPoint = hold::hit
        val detail = async(Dispatchers.Default) { calendar.reconcile(id) }
        hold.reached.await()
        assertEquals(1, calendar.reconcileOpen())
        hold.release.complete(Unit)
        assertEquals(CalendarOutcome.Done, detail.await())
        assertEquals(1, rig.port.events.size)
        assertEquals(1, rig.port.count("insert"))
        assertEquals(LinkState.LINKED, rig.state(id))
    }

    @Test
    fun theDetailOpeningWhileTheListReconcilesDoesNotWriteAgain(): Unit = runBlocking {
        rig.enable()
        val id = pendingInsert()
        val hold = Hold(CalendarPoints.AFTER_PENDING)
        rig.atPoint = hold::hit
        val list = async(Dispatchers.Default) { calendar.reconcileOpen() }
        hold.reached.await()
        assertEquals(CalendarOutcome.Busy, calendar.reconcile(id))
        hold.release.complete(Unit)
        assertEquals(1, list.await())
        assertEquals(1, rig.port.events.size)
        assertEquals(1, rig.port.count("insert"))
        assertEquals(LinkState.LINKED, rig.state(id))
    }

    @Test
    fun removeAllCountsWaitingAndStillThereAndTryAgainWorksOnLeftovers(): Unit = runBlocking {
        rig.port.softDeleteSynced = true
        rig.enable()
        val first = rig.create()
        rig.add(first)
        rig.port.events.single().syncId = "s1"
        val report = calendar.removeAll()
        assertEquals(RemoveAllReport(0, 0, 0, 0, waiting = 1), report)
        assertTrue(report.hasProblems)
        val event = rig.port.events.single()
        rig.port.undelete(event)
        calendar.reconcile(first)
        rig.port.undelete(event)
        calendar.reconcile(first)
        assertEquals(RemoveAllReport(0, 0, 0, 0, stillThere = 1), calendar.removeAll())
        assertEquals(CalendarOutcome.Removed(0, 0, waiting = 1), calendar.tryAgain(first))
    }

    @Test
    fun aLeftoverIsListedWithItsEventIdAndCanBeTriedAgain(): Unit = runBlocking {
        rig.port.softDeleteSynced = true
        rig.enable()
        val id = rig.create()
        rig.add(id)
        val event = rig.port.events.single()
        event.syncId = "s1"
        calendar.remove(id)
        rig.writer.forgetAndDelete(id)
        val leftover = calendar.observeLeftovers().first().single()
        assertEquals(event.id, leftover.eventId)
        assertEquals(event.start, leftover.startMs)
        assertFalse(leftover.stillThere)
        assertFalse(leftover.allDay)
        rig.port.undelete(event)
        assertEquals(0, calendar.reconcileOpen())
        rig.port.undelete(event)
        rig.writer.reconcileLeftovers()
        assertTrue(calendar.observeLeftovers().first().single().stillThere)
        assertEquals(CalendarOutcome.Removed(0, 0, waiting = 1), calendar.tryAgainLeftover(leftover.key))
    }

    private companion object {
        const val WAIT_MS = 5_000L
    }
}
