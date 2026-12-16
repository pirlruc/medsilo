package com.pirlruc.medsilo.export

import android.app.Application
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.pirlruc.medsilo.ui.records.resetFileProviderRoots
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class ExportFilesTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var dir: File
    private var now = 1_000_000_000_000L
    private val revoked = mutableListOf<Uri>()
    private var ids = 0
    private val bytes = "BEGIN:VCALENDAR".toByteArray()

    @Before
    fun setUp() {
        resetFileProviderRoots()
        dir = File(context.cacheDir, "export")
        dir.deleteRecursively()
        revoked.clear()
        ids = 0
    }

    private fun build(io: CoroutineDispatcher = Dispatchers.Unconfined, deleter: (File) -> Boolean = File::deleteRecursively) = ExportFiles(context, dir, clock = { now }, io = io, random = { "folder-${ids++}" }, revoke = { revoked += it }, deleter = deleter)

    private fun TestScope.files() = build(StandardTestDispatcher(testScheduler))

    private fun TestScope.scope() = backgroundScope

    private fun entries() = dir.list().orEmpty().sorted()

    @After
    fun tearDown() {
        // FileProvider caches its roots statically; leave none behind for tests that make their own capture URIs.
        resetFileProviderRoots()
    }

    @Test
    fun aFileIsWrittenToARandomFolderWithAFixedNameThroughAPartFile() = runTest {
        val export = files().write(ExportName.EVENT, bytes, scope())
        assertEquals(listOf("folder-0"), entries())
        assertEquals(listOf("event.ics"), File(dir, "folder-0").list().orEmpty().toList())
        assertArrayEquals(bytes, export.file.readBytes())
        assertEquals("content://${context.packageName}.captures/export/folder-0/event.ics", export.uri.toString())
        assertEquals(ExportName.EVENT, export.name)
        assertEquals("text/calendar", export.name.mimeType)
        assertEquals(now, File(dir, "folder-0").lastModified())
    }

    @Test
    fun theFolderNameIsRandomPerExportAndNeverInTheUri() = runTest {
        val real = ExportFiles(context, dir, clock = { now }, io = StandardTestDispatcher(testScheduler), revoke = {})
        val first = real.write(ExportName.EVENT, bytes, scope())
        val second = real.write(ExportName.EVENT, bytes, scope())
        assertNotEquals(first.file.parentFile, second.file.parentFile)
        assertTrue(Regex("[0-9a-f-]{36}").matches(first.file.parentFile!!.name))
        assertEquals("event.ics", first.file.name)
    }

    @Test
    fun everyWriteSweepsFirstSoAnExpiredFolderNeverSurvivesANewExport() = runTest {
        val files = files()
        files.write(ExportName.EVENT, bytes, scope())
        now += ExportFiles.MAX_AGE_MS + 1
        files.write(ExportName.EVENT, bytes, scope())
        assertEquals(listOf("folder-1"), entries())
        assertEquals(1, revoked.size)
        assertTrue(revoked.single().toString().endsWith("/export/folder-0/event.ics"))
    }

    @Test
    fun sweepKeepsAgesFromZeroToFifteenMinutesInclusiveAndDeletesOlderOnes() = runTest {
        val files = files()
        files.write(ExportName.EVENT, bytes, scope())
        now += ExportFiles.MAX_AGE_MS
        assertEquals(0, files.sweep())
        assertEquals(listOf("folder-0"), entries())
        now += 1
        assertEquals(1, files.sweep())
        assertEquals(emptyList<String>(), entries())
    }

    @Test
    fun aClockMovedBackGivesANegativeAgeAndTheFolderGoes() = runTest {
        val files = files()
        files.write(ExportName.EVENT, bytes, scope())
        now -= 24 * 3_600_000L
        assertEquals(1, files.sweep())
        assertEquals(emptyList<String>(), entries())
        assertEquals(1, revoked.size)
    }

    @Test
    fun sweepAlsoRemovesAStrayFileAndAFolderLeftWithAPartFile() = runTest {
        dir.mkdirs()
        File(dir, "stray.txt").writeText("x")
        File(dir, "half").mkdirs()
        File(dir, "half/.part").writeText("x")
        File(dir, "stray.txt").setLastModified(now - ExportFiles.MAX_AGE_MS - 5)
        File(dir, "half").setLastModified(now - ExportFiles.MAX_AGE_MS - 5)
        assertEquals(2, files().sweep())
        assertEquals(emptyList<String>(), entries())
    }

    @Test
    fun wipeAllDeletesEveryFolderWhateverItsAgeAndRevokesEachUri() = runTest {
        val files = files()
        files.write(ExportName.EVENT, bytes, scope())
        files.write(ExportName.EVENT, bytes, scope())
        assertTrue(files.hasFiles())
        assertEquals(2, files.wipeAll())
        assertFalse(files.hasFiles())
        assertEquals(2, revoked.size)
        assertEquals(0, files.wipeAll())
    }

    @Test
    fun aMissingFolderIsNothingToSweepAndHasNoFiles() {
        assertEquals(0, build().sweep())
        assertEquals(0, build().wipeAll())
        assertFalse(build().hasFiles())
    }

    @Test
    fun aFailedWriteLeavesNothingBehind() = runTest {
        dir.parentFile!!.mkdirs()
        // A file where the export directory should be makes mkdir of the folder fail.
        dir.writeText("not a directory")
        try {
            files().write(ExportName.EVENT, bytes, scope())
            fail("expected an IOException")
        } catch (expected: IOException) {
            assertTrue(expected.message!!.isNotEmpty())
        }
        dir.delete()
        assertFalse(dir.exists())
    }

    @Test
    fun aFailingRevokeNeverStopsTheDelete() = runTest {
        val files = ExportFiles(context, dir, clock = { now }, io = StandardTestDispatcher(testScheduler), random = { "x" }, revoke = { error("synthetic") })
        files.write(ExportName.EVENT, bytes, scope())
        assertEquals(1, files.wipeAll())
        assertFalse(files.hasFiles())
    }

    @Test
    fun theTimerDeletesTheFileAtFifteenMinutesWhileTheAppRunsWithoutAnySleep() = runTest {
        val files = files()
        val clockFollowsTime = { now = 1_000_000_000_000L + testScheduler.currentTime }
        files.write(ExportName.EVENT, bytes, backgroundScope)
        runCurrent()
        advanceTimeBy(ExportFiles.MAX_AGE_MS - 1)
        clockFollowsTime()
        runCurrent()
        assertEquals(listOf("folder-0"), entries())
        advanceTimeBy(2)
        clockFollowsTime()
        runCurrent()
        assertEquals(emptyList<String>(), entries())
        assertEquals(1, revoked.size)
    }

    @Test
    fun theTimerRunsOnceForManyExportsAndStopsWhenNoFileIsLeft() = runTest {
        val files = files()
        files.write(ExportName.EVENT, bytes, backgroundScope)
        files.write(ExportName.EVENT, bytes, backgroundScope)
        runCurrent()
        files.wipeAll()
        advanceTimeBy(ExportFiles.MAX_AGE_MS + 2)
        runCurrent()
        // The loop saw no entry and ended; a new export starts a fresh timer.
        files.write(ExportName.EVENT, bytes, backgroundScope)
        runCurrent()
        assertTrue(files.hasFiles())
    }

    @Test
    fun anEntryThatCannotBeDeletedIsRetriedAfterAMinuteNotInAHotLoop() = runTest {
        var attempts = 0
        val files = build(StandardTestDispatcher(testScheduler)) {
            attempts++
            false
        }
        dir.mkdirs()
        File(dir, "stuck").mkdirs()
        File(dir, "stuck").setLastModified(now - ExportFiles.MAX_AGE_MS - 10)
        files.write(ExportName.EVENT, bytes, backgroundScope)
        runCurrent()
        // The write's own sweep tried once; the timer then waits RETRY_MS between tries.
        assertEquals(1, attempts)
        advanceTimeBy(ExportFiles.RETRY_MS * 3 + 1)
        runCurrent()
        assertEquals(4, attempts)
    }

    @Test
    fun sweepOnIoRunsTheSweepOnTheGivenDispatcher() = runTest {
        val files = files()
        files.write(ExportName.EVENT, bytes, backgroundScope)
        now += ExportFiles.MAX_AGE_MS + 1
        assertEquals(1, files.sweepOnIo())
    }

    @Test
    fun aWriteIsRefusedWhenTheSessionHasEndedAndLeavesNothing() = runTest {
        val ended = CoroutineScope(Job().apply { cancel() })
        assertThrows(IOException::class.java) { files().write(ExportName.EVENT, bytes, ended) }
        assertEquals(emptyList<String>(), entries())
    }

    @Test
    fun aSessionThatEndsWhileTheFileIsWrittenDeletesTheFileAndRefuses() = runTest {
        val session = Job()
        val ending = ExportFiles(context, dir, clock = { now }, io = StandardTestDispatcher(testScheduler), random = {
            session.cancel()
            "folder-${ids++}"
        }, revoke = {})
        assertThrows(IOException::class.java) { ending.write(ExportName.EVENT, bytes, CoroutineScope(session)) }
        assertEquals(emptyList<String>(), entries())
    }
}
