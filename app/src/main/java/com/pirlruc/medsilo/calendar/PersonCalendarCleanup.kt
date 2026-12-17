package com.pirlruc.medsilo.calendar

import com.pirlruc.medsilo.domain.appointment.CalendarLink
import com.pirlruc.medsilo.domain.appointment.LinkState
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout

/**
 * What the cleanup did for one person, in whole events. [removed] events were confirmed gone by a probe that also sees
 * soft-deleted rows; [waiting] were deleted locally but the calendar has not synced the delete; [stillThere] are live in the
 * calendar after the delete (they came back). The database is wiped afterwards, so MedSilo can no longer check [waiting] and
 * [stillThere]. [failed] links could not be
 * finished (a provider call failed); [extraCopies] events with MedSilo's hidden id were left because they differ from what
 * MedSilo wrote; [handedOff] events were opened in the calendar app and MedSilo never controlled them; [skipped] managed
 * events were left in place because calendar updates were off, the permission was off or the phone has no calendar storage.
 * After a timeout, [notReached] managed links were read but not finished (one whose provider call was in flight counts
 * here), and [unchecked] means the time ran out before the links were read, so this person's events may still be in the
 * calendar.
 */
data class CleanupReport(
    val removed: Int = 0,
    val waiting: Int = 0,
    val stillThere: Int = 0,
    val failed: Int = 0,
    val extraCopies: Int = 0,
    val handedOff: Int = 0,
    val skipped: Int = 0,
    val notReached: Int = 0,
    val unchecked: Boolean = false,
) {
    /** True when something was left or failed, so the person must be told. Removed events alone need no line. */
    val needsAttention: Boolean
        get() = failed + extraCopies + skipped + handedOff + notReached + waiting + stillThere > 0 || unchecked
}

/** Why the cleanup read nothing and touched nothing. */
enum class SkipReason {
    /** The registry is not readable, the person is the owner or unknown, or the keyring is closed. */
    NOT_READY,

    /** The file is missing, empty or not safe to read (see `recordsIntact`). */
    NO_FILE,

    /** The key is missing, or the file could not be opened or read. */
    UNREADABLE,
}

/**
 * How the cleanup ended. Everything but [Cancelled] lets the delete go on: owner decision 6 says the cleanup never blocks.
 * [Cancelled] means the session was closed (a lock-eviction or a switch) and the caller must not delete.
 * [quiesced] is held while the writer of the open person refuses new work; resume it when the delete does not happen.
 */
sealed interface CleanupResult {
    /** Writer hold to release when the delete was not reached or failed; null when that person was not open. */
    val quiesced: QuiesceToken?

    /** Every link was handled; see [report]. */
    data class Done(val report: CleanupReport, override val quiesced: QuiesceToken?) : CleanupResult

    /** Nothing was read, for [reason]. */
    data class Skipped(val reason: SkipReason, val report: CleanupReport, override val quiesced: QuiesceToken?) : CleanupResult

    /** The 10 seconds ran out; [report] is what was done by then, with [CleanupReport.notReached] or [CleanupReport.unchecked] set. */
    data class TimedOut(val report: CleanupReport, override val quiesced: QuiesceToken?) : CleanupResult

    /** Something other than a cancellation went wrong ([report] is what was done by then). The delete still goes on. */
    data class Failed(val report: CleanupReport, override val quiesced: QuiesceToken?) : CleanupResult

    /** The session was closed while it ran. Nothing may be deleted. */
    data class Cancelled(override val quiesced: QuiesceToken?) : CleanupResult
}

/** What the cleanup needs from the app container, so a test can supply its own. */
internal interface CleanupHost {
    /** True when the registry is readable and lists [id], [id] is not the owner, and the keyring is open. */
    fun ready(id: String): Boolean

    /** A scope whose job is the current vault job, on the IO dispatcher: a lock or switch cancels what runs in it. */
    fun scope(): CoroutineScope

    /** Cancelled sessions of [id] that may still be running; the cleanup waits for them before it touches the provider. */
    fun retiredJobs(id: String): List<Job>

    /** The writer of [id] when that person is the one open now, otherwise null. */
    fun openWriter(id: String): CalendarWriter?

    /** The named database file of [id]; it may not exist. */
    fun databaseFile(id: String): File

    /** True when [id]'s records may be opened safely (a missing file with attachments, or a stray log, is not). */
    fun recordsIntact(id: String): Boolean

    /** A copy of [id]'s database key, or null while locked. The caller zeroes it. */
    fun personKeyCopy(id: String): ByteArray?
}

/**
 * Removes a person's calendar events before the person is deleted. It is best effort and never part of `deletePerson`:
 * it opens the named file read-only (no Room, no create), reads the links, zeroes the key, and only then calls the provider.
 * Events are removed by the one deletion rule; the database is never written. It first waits for the person's
 * cancelled sessions to finish, so no old writer is still calling the provider. It runs on the vault's IO scope under a
 * timeout and returns a [CleanupResult]; it throws only when the caller itself is cancelled.
 */
internal class PersonCalendarCleanup(
    private val host: CleanupHost,
    private val reader: PersonDatabaseReader,
    private val port: CalendarPort,
    private val permission: CalendarPermission,
    private val hook: CalendarHook = CalendarHook.NONE,
    private val timeoutMs: Long = TIMEOUT_MS,
) {
    /** What has been done so far, readable by the caller after a timeout. */
    private class Progress {
        @Volatile var report = CleanupReport()

        @Volatile var token: QuiesceToken? = null

        /** Managed links after the read; null until the links were read. */
        @Volatile var managed: Int? = null

        /** Managed links finished so far. */
        @Volatile var handled = 0
    }

    /** Runs the cleanup for [id]. */
    suspend fun run(id: String): CleanupResult {
        val progress = Progress()
        val work = host.scope().async { gather(id, progress) }
        return try {
            withTimeout(timeoutMs) { work.await() }
        } catch (_: TimeoutCancellationException) {
            work.cancel()
            CleanupResult.TimedOut(timedOutReport(progress), progress.token)
        } catch (_: CancellationException) {
            work.cancel()
            callerStillActive(progress)
            CleanupResult.Cancelled(progress.token)
        } catch (_: Exception) {
            // Never part of the delete: whatever failed, the person is still deleted. Only the fact is kept, never the message.
            work.cancel()
            CleanupResult.Failed(progress.report.copy(failed = progress.report.failed + 1), progress.token)
        }
    }

    private fun timedOutReport(progress: Progress): CleanupReport =
        progress.managed?.let { progress.report.copy(notReached = it - progress.handled) }
            ?: progress.report.copy(unchecked = true)

    /** A cancelled caller is not a closed session: it releases the writer and passes the cancellation on. */
    private suspend fun callerStillActive(progress: Progress) {
        try {
            currentCoroutineContext().ensureActive()
        } catch (own: CancellationException) {
            progress.token?.resume()
            throw own
        }
    }

    private suspend fun gather(id: String, progress: Progress): CleanupResult {
        if (!host.ready(id)) return skipped(SkipReason.NOT_READY, progress)
        host.retiredJobs(id).forEach { it.join() }
        progress.token = host.openWriter(id)?.quiesce()
        val file = host.databaseFile(id)
        if (!(file.isFile && file.length() > 0L && host.recordsIntact(id))) return skipped(SkipReason.NO_FILE, progress)
        val read = readLinks(id, file) ?: return skipped(SkipReason.UNREADABLE, progress)
        val managed = read.links.filter { it.state.managesEvent }
        progress.managed = managed.size
        hook.at(CalendarPoints.CLEANUP_READ)
        progress.report = reap(read, managed, progress)
        hook.at(CalendarPoints.CLEANUP_DONE)
        return CleanupResult.Done(progress.report, progress.token)
    }

    private fun skipped(reason: SkipReason, progress: Progress): CleanupResult =
        CleanupResult.Skipped(reason, progress.report, progress.token)

    /** Reads the links with a copy of the key and zeroes it, closed file first, before any provider call. */
    private fun readLinks(id: String, file: File): PersonLinks? {
        val key = host.personKeyCopy(id) ?: return null
        try {
            return reader.readLinks(file, key)
        } finally {
            key.fill(0)
        }
    }

    private suspend fun reap(read: PersonLinks, managed: List<CalendarLink>, progress: Progress): CleanupReport {
        val guarded = GuardedCalendarPort(port, currentCoroutineContext())
        var report = CleanupReport(handedOff = read.links.count { it.state == LinkState.HANDED_OFF })
        if (managed.isEmpty()) return report
        if (!providerReady(read.directEnabled, guarded)) {
            progress.handled = managed.size
            return report.copy(skipped = managed.size)
        }
        for (link in managed) {
            currentCoroutineContext().ensureActive()
            val reaped = CalendarReaper.remove(guarded, link)
            report = report.copy(
                removed = report.removed + reaped.removed,
                waiting = report.waiting + reaped.waiting,
                stillThere = report.stillThere + reaped.stillThere,
                failed = report.failed + reaped.failed,
                extraCopies = report.extraCopies + reaped.extraCopies,
            )
            progress.report = report
            progress.handled++
        }
        return report
    }

    private fun providerReady(directEnabled: Boolean, port: CalendarPort): Boolean = directEnabled &&
        permission.granted() &&
        try {
            port.available()
        } catch (_: CalendarPortException) {
            false
        }

    private companion object {
        const val TIMEOUT_MS = 10_000L
    }
}
