package com.pirlruc.medsilo.data.ocr

import android.app.Application
import android.os.ParcelFileDescriptor
import com.pirlruc.medsilo.domain.lab.parse.OcrPage
import com.pirlruc.medsilo.domain.record.AttachmentInfo
import com.pirlruc.medsilo.domain.record.MediaType
import com.pirlruc.medsilo.ui.records.FakePages
import com.pirlruc.medsilo.ui.records.FakeRecordsData
import com.pirlruc.medsilo.ui.records.RecordSamples
import com.pirlruc.medsilo.ui.records.syntheticPng
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], application = Application::class)
class LabScannerTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val data = FakeRecordsData()
    private val recognizer = FakeRecognizer()
    private val permit = Semaphore(1)
    private var pages: FakePages? = null
    private val image = RecordSamples.attachment("img", type = MediaType.PNG)
    private val pdf = RecordSamples.attachment("doc", type = MediaType.PDF)

    private fun TestScope.scanner(timeoutMs: Long = 20_000): LabScanner {
        val io = StandardTestDispatcher(testScheduler)
        data.pdf = { ParcelFileDescriptor.open(File(folder.root, "f").apply { writeText("x") }, ParcelFileDescriptor.MODE_READ_ONLY) }
        val rasterizer = PageRasterizer(data, io) { pages }
        return LabScanner(data, rasterizer, recognizer, permit, io, { LocalDate.of(2026, 3, 4) }, timeoutMs)
    }

    private fun pdfWith(count: Int, failing: Set<Int> = emptySet()): FakePages = FakePages(count, failing).also { pages = it }

    @Test
    fun anImageIsReadAsOnePageAndTheSessionIsClosedOnce() = runTest {
        data.streams["img"] = syntheticPng()
        val seen = mutableListOf<Pair<Int, Int>>()
        val result = scanner().scan(image) { page, total -> seen += page to total } as ScanResult.Read
        assertEquals(listOf(1 to 1), seen)
        assertEquals("Glicose 95 mg/dL 70 - 110", result.text)
        assertEquals("glucose", result.report.rows.single().analyteId)
        assertFalse(result.report.truncated)
        assertEquals(1, recognizer.sessions.single().closed)
        assertEquals(1, permit.availablePermits)
    }

    @Test
    fun severalPdfPagesAreReadInOrderAndTheFileIsClosed() = runTest {
        val file = pdfWith(3)
        recognizer.pageOf = { FakeRecognizer.synthetic(listOf("Creatinina 0,9 mg/dL 0,6 - 1,2 p$it")) }
        val seen = mutableListOf<Pair<Int, Int>>()
        val result = scanner().scan(pdf) { page, total -> seen += page to total } as ScanResult.Read
        assertEquals(listOf(1 to 3, 2 to 3, 3 to 3), seen)
        assertEquals(listOf(0 to 2400, 1 to 2400, 2 to 2400), file.longSides)
        assertEquals(1, file.closed)
        assertEquals(3, result.text.lines().size)
        assertTrue(recognizer.sessions.single().handoffs.all { it.recycles == 1 && it.released == 1 })
    }

    @Test
    fun moreThanTwelvePagesReadTwelveAndSayTruncated() = runTest {
        val file = pdfWith(15)
        val result = scanner().scan(pdf) as ScanResult.Read
        assertTrue(result.report.truncated)
        assertEquals(12, file.longSides.size)
        assertEquals(12, recognizer.sessions.single().handoffs.size)
    }

    @Test
    fun anOversizedImageIsRefusedWithoutDecoding() = runTest {
        data.streams["img"] = hugePngHeader()
        assertEquals(ScanResult.Failed(ScanFailure.TOO_LARGE), scanner().scan(image))
        assertTrue(recognizer.sessions.isEmpty())
    }

    @Test
    fun anUndecodableFileOrPdfIsUnreadable() = runTest {
        data.streams["img"] = byteArrayOf(1, 2, 3)
        assertEquals(ScanResult.Failed(ScanFailure.UNREADABLE), scanner().scan(image))
        pages = null
        assertEquals(ScanResult.Failed(ScanFailure.UNREADABLE), scanner().scan(pdf))
        pdfWith(2, failing = setOf(0))
        assertEquals(ScanResult.Failed(ScanFailure.UNREADABLE), scanner().scan(pdf))
        assertEquals(1, permit.availablePermits)
        assertEquals(1, pages!!.closed)
    }

    @Test
    fun noLinesIsNoText() = runTest {
        data.streams["img"] = syntheticPng()
        recognizer.pageOf = { FakeRecognizer.synthetic(emptyList()) }
        assertEquals(ScanResult.NoText, scanner().scan(image))
        recognizer.pageOf = { FakeRecognizer.synthetic(listOf("  ", "\u0007")) }
        assertEquals(ScanResult.NoText, scanner().scan(image))
    }

    @Test
    fun linesWithoutRowsAreReadWithNoRows() = runTest {
        data.streams["img"] = syntheticPng()
        recognizer.pageOf = { FakeRecognizer.synthetic(listOf("Laboratorio Sintetico", "Relatorio")) }
        val result = scanner().scan(image) as ScanResult.Read
        assertEquals(emptyList<Any>(), result.report.rows)
        assertEquals("Laboratorio Sintetico\nRelatorio", result.text)
    }

    @Test
    fun aNullRecognitionIsARecognizerError() = runTest {
        data.streams["img"] = syntheticPng()
        recognizer.pageOf = { null }
        assertEquals(ScanResult.Failed(ScanFailure.RECOGNIZER_ERROR), scanner().scan(image))
        assertEquals(1, permit.availablePermits)
    }

    @Test
    fun aRecognizerThatNeverAnswersTimesOutAndTheLateResultIsDropped() = runTest {
        data.streams["img"] = syntheticPng()
        recognizer.manual = true
        val outcome = async { scanner(timeoutMs = 1_000).scan(image) }
        runCurrent()
        advanceTimeBy(1_001)
        assertEquals(ScanResult.Failed(ScanFailure.TIMEOUT), outcome.await())
        val session = recognizer.sessions.single()
        assertEquals(0, permit.availablePermits)
        assertEquals(1, session.closed)
        session.complete(0, FakeRecognizer.synthetic(listOf("late")))
        assertEquals(1, permit.availablePermits)
        assertEquals(1, session.handoffs.single().recycles)
    }

    @Test
    fun waitingTooLongForThePermitTimesOut() = runTest {
        data.streams["img"] = syntheticPng()
        permit.acquire()
        val outcome = async { scanner(timeoutMs = 500).scan(image) }
        runCurrent()
        advanceTimeBy(501)
        assertEquals(ScanResult.Failed(ScanFailure.TIMEOUT), outcome.await())
        assertEquals(0, permit.availablePermits)
        assertEquals(0, recognizer.sessions.single().handoffs.size)
    }

    @Test
    fun aLockDuringRecognitionEndsTheScanAtOnceAndTheLateCompletionIsDropped() = runTest {
        data.streams["img"] = syntheticPng()
        recognizer.manual = true
        val outcome = async { scanner().scan(image) }
        runCurrent()
        val session = recognizer.sessions.single()
        assertEquals(1, session.handoffs.size)
        data.closeVault()
        assertEquals(ScanResult.Failed(ScanFailure.LOCKED), outcome.await())
        assertEquals(1, session.closed)
        assertEquals(0, permit.availablePermits)
        assertFalse(session.handoffs.single().bitmap.isRecycled)
        session.complete(0, FakeRecognizer.synthetic(listOf("late text")))
        assertTrue(session.handoffs.single().bitmap.isRecycled)
        assertEquals(1, session.handoffs.single().recycles)
        assertEquals(1, session.handoffs.single().released)
        assertEquals(1, permit.availablePermits)
    }

    @Test
    fun aLockDuringRenderRecyclesTheBitmapAndReturnsThePermit() = runTest {
        val file = pdfWith(2)
        val gate = CompletableDeferred<Unit>()
        file.gate = gate
        val outcome = async { scanner().scan(pdf) }
        runCurrent()
        data.closeVault()
        runCurrent()
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(ScanResult.Failed(ScanFailure.LOCKED), outcome.await())
        assertEquals(1, file.bitmaps.size)
        assertTrue(file.bitmaps.single().isRecycled)
        assertEquals(1, permit.availablePermits)
        assertEquals(1, file.closed)
        assertEquals(0, recognizer.sessions.single().handoffs.size)
    }

    @Test
    fun theCallersCancellationStopsTheVaultChild() = runTest {
        data.streams["img"] = syntheticPng()
        recognizer.manual = true
        val outcome = async { scanner().scan(image) }
        runCurrent()
        outcome.cancel()
        assertTrue(runCatching { outcome.await() }.exceptionOrNull() is CancellationException)
        val session = recognizer.sessions.single()
        assertEquals(1, session.closed)
        session.complete(0, null)
        assertEquals(1, permit.availablePermits)
    }

    @Test
    fun aSecondScanWaitsForTheFirstNativeCompletion() = runTest {
        data.streams["img"] = syntheticPng()
        recognizer.manual = true
        val first = async { scanner().scan(image) }
        runCurrent()
        data.closeVault()
        assertEquals(ScanResult.Failed(ScanFailure.LOCKED), first.await())
        val second = async { scanner().scan(image) }
        runCurrent()
        assertEquals(1, recognizer.sessions.size - 1)
        assertEquals(0, recognizer.sessions[1].handoffs.size)
        recognizer.sessions[0].complete(0, null)
        runCurrent()
        assertEquals(1, recognizer.sessions[1].handoffs.size)
        recognizer.sessions[1].complete(0, FakeRecognizer.synthetic(listOf("Glicose 95 mg/dL")))
        assertTrue(second.await() is ScanResult.Read)
        assertEquals(1, permit.availablePermits)
    }

    @Test
    fun theExifRotationReachesTheRecognizer() = runTest {
        data.streams["img"] = withExifOrientation(syntheticJpeg(), 6)
        val info: AttachmentInfo = RecordSamples.attachment("img", type = MediaType.JPEG)
        scanner().scan(info)
        assertEquals(90, recognizer.sessions.single().handoffs.single().rotationDegrees)
        data.streams["img"] = syntheticJpeg()
        scanner().scan(info)
        assertEquals(0, recognizer.sessions.last().handoffs.single().rotationDegrees)
    }

    @Test
    fun uprightSizesSwapAtNinetyAndTwoSeventy() {
        assertEquals(OcrPage(30, 20, emptyList()), uprightPage(30, 20, 0, emptyList()))
        assertEquals(OcrPage(30, 20, emptyList()), uprightPage(30, 20, 180, emptyList()))
        assertEquals(OcrPage(20, 30, emptyList()), uprightPage(30, 20, 90, emptyList()))
        assertEquals(OcrPage(20, 30, emptyList()), uprightPage(30, 20, 270, emptyList()))
    }
}
