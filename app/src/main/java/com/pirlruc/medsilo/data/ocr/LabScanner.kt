package com.pirlruc.medsilo.data.ocr

import com.pirlruc.medsilo.domain.lab.OcrText
import com.pirlruc.medsilo.domain.lab.parse.LabReportParser
import com.pirlruc.medsilo.domain.lab.parse.OcrDocument
import com.pirlruc.medsilo.domain.lab.parse.OcrPage
import com.pirlruc.medsilo.domain.lab.parse.ParserLimits
import com.pirlruc.medsilo.domain.record.AttachmentInfo
import com.pirlruc.medsilo.ui.records.RecordsData
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Reads one attachment's lab values on this device. It runs as a vault child, so a lock or person switch cancels it;
 * the caller's own cancellation does too. The scan persists nothing and logs nothing: the caller owns the text.
 *
 * At most one page bitmap is alive in the whole process: [permit] (shared by every scanner, one permit) is taken
 * before a page is rendered and returned by the recogniser when it has recycled the bitmap, which can be after this
 * scan has been cancelled.
 */
class LabScanner(
    private val data: RecordsData,
    private val rasterizer: PageRasterizer,
    private val recognizer: TextRecognizerPort,
    private val permit: Semaphore,
    private val cpu: CoroutineDispatcher = Dispatchers.Default,
    private val today: () -> LocalDate = LocalDate::now,
    private val timeoutMs: Long = TIMEOUT_MS,
) {
    /** Reads [info] and reports progress as (page, pages). A lock ends the scan with [ScanFailure.LOCKED]. */
    suspend fun scan(info: AttachmentInfo, onPage: (page: Int, pages: Int) -> Unit = { _, _ -> }): ScanResult = try {
        data.inVaultCancellable { scanInVault(info, onPage) }
    } catch (_: CancellationException) {
        // The vault was cancelled while the caller was not; the caller's own cancellation is rethrown here.
        currentCoroutineContext().ensureActive()
        ScanResult.Failed(ScanFailure.LOCKED)
    }

    private suspend fun scanInVault(info: AttachmentInfo, onPage: (Int, Int) -> Unit): ScanResult {
        val source = when (val opened = rasterizer.open(info)) {
            RasterOpen.TooLarge -> return ScanResult.Failed(ScanFailure.TOO_LARGE)
            RasterOpen.Unreadable -> return ScanResult.Failed(ScanFailure.UNREADABLE)
            is RasterOpen.Ready -> opened.source
        }
        val session = recognizer.open()
        try {
            return readPages(source, session, onPage)
        } finally {
            withContext(NonCancellable) { source.close() }
            session.close()
        }
    }

    private suspend fun readPages(source: RasterSource, session: RecognizerSession, onPage: (Int, Int) -> Unit): ScanResult {
        val count = minOf(source.pageCount, ParserLimits().maxPages)
        val pages = ArrayList<OcrPage>(count)
        for (index in 0 until count) {
            onPage(index + 1, count)
            when (val outcome = readPage(source, session, index)) {
                is PageOutcome.Read -> pages += outcome.page
                is PageOutcome.Stopped -> return ScanResult.Failed(outcome.reason)
            }
        }
        return withContext(cpu) {
            val document = OcrDocument(pages)
            val text = OcrText.join(document)
            if (text.isBlank()) {
                ScanResult.NoText
            } else {
                val report = LabReportParser.parse(document, today())
                ScanResult.Read(report.copy(truncated = report.truncated || source.pageCount > count), text)
            }
        }
    }

    private suspend fun readPage(source: RasterSource, session: RecognizerSession, index: Int): PageOutcome {
        if (!acquirePermit()) return PageOutcome.Stopped(ScanFailure.TIMEOUT)
        val raster = try {
            withContext(NonCancellable) { source.page(index) }
        } catch (error: Throwable) {
            permit.release()
            throw error
        }
        if (raster == null) {
            permit.release()
            return PageOutcome.Stopped(ScanFailure.UNREADABLE)
        }
        if (!currentCoroutineContext().isActive) {
            raster.bitmap.recycle()
            permit.release()
            currentCoroutineContext().ensureActive()
        }
        // No suspension point from here to the hand-off: the recogniser now owns the bitmap and the permit.
        val page = try {
            withTimeout(timeoutMs) { session.recognize(raster.bitmap, raster.rotationDegrees, permit::release) }
        } catch (_: TimeoutCancellationException) {
            return PageOutcome.Stopped(ScanFailure.TIMEOUT)
        }
        return page?.let { PageOutcome.Read(it) } ?: PageOutcome.Stopped(ScanFailure.RECOGNIZER_ERROR)
    }

    /** False when the permit did not come free in time. A permit taken just as the timeout fires is handed back. */
    private suspend fun acquirePermit(): Boolean {
        var held = false
        val done = withTimeoutOrNull(timeoutMs) {
            permit.acquire()
            held = true
        }
        if (done == null && held) permit.release()
        return done != null
    }

    private sealed interface PageOutcome {
        data class Read(val page: OcrPage) : PageOutcome

        data class Stopped(val reason: ScanFailure) : PageOutcome
    }

    companion object {
        /** Longest wait for the permit, and for one page's recognition. */
        const val TIMEOUT_MS: Long = 20_000
    }
}
