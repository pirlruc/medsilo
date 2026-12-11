package com.pirlruc.medsilo.data.ocr

import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import com.pirlruc.medsilo.data.files.PdfPages
import com.pirlruc.medsilo.data.files.SampledDecoder
import com.pirlruc.medsilo.domain.lab.ExifOrientation
import com.pirlruc.medsilo.domain.record.AttachmentInfo
import com.pirlruc.medsilo.domain.record.MediaType
import com.pirlruc.medsilo.ui.records.RecordsData
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** A page bitmap and the clockwise rotation that makes it upright. The receiver owns the bitmap. */
data class RasterPage(val bitmap: Bitmap, val rotationDegrees: Int)

/** What [PageRasterizer.open] found. */
sealed interface RasterOpen {
    data class Ready(val source: RasterSource) : RasterOpen

    /** The file cannot be decrypted, decoded, or opened as a PDF. */
    data object Unreadable : RasterOpen

    /** An image whose decoded size would be unsafe (decompression-bomb guard). */
    data object TooLarge : RasterOpen
}

/** Pages of one open file. */
interface RasterSource {
    val pageCount: Int

    /**
     * The bitmap of page [index], or null. The caller runs it under `NonCancellable` so a finished render is never lost:
     * it then checks `ensureActive()` and recycles the bitmap itself if cancelled.
     */
    suspend fun page(index: Int): RasterPage?

    /** Releases the file. The caller runs it under `NonCancellable`. */
    suspend fun close()
}

/**
 * Turns an attachment into page bitmaps sized for recognition: an image decoded to at most [MAX_IMAGE_SIDE] with its
 * EXIF rotation, or a PDF rendered page by page onto white with a longer side of [PDF_LONG_SIDE]. Decrypted bytes
 * never touch disk beyond the existing unlinked `view/` scratch file.
 */
class PageRasterizer(
    private val data: RecordsData,
    private val io: CoroutineDispatcher,
    private val openPages: suspend (ParcelFileDescriptor) -> PdfPages?,
) {
    suspend fun open(info: AttachmentInfo): RasterOpen = if (info.mediaType == MediaType.PDF) openPdf(info) else openImage(info)

    private suspend fun openImage(info: AttachmentInfo): RasterOpen {
        val bounds = withContext(io) { SampledDecoder.bounds { data.openStream(info) } } ?: return RasterOpen.Unreadable
        if (bounds.first.toLong() * bounds.second > MAX_PIXELS) return RasterOpen.TooLarge
        return RasterOpen.Ready(ImageSource(info, bounds))
    }

    private suspend fun openPdf(info: AttachmentInfo): RasterOpen {
        val pages = withContext(NonCancellable) { data.openPdf(info)?.let { openPages(it) } }
        return if (pages == null || pages.pageCount <= 0) {
            pages?.close()
            RasterOpen.Unreadable
        } else {
            RasterOpen.Ready(PdfSource(pages))
        }
    }

    private inner class ImageSource(private val info: AttachmentInfo, private val bounds: Pair<Int, Int>) : RasterSource {
        override val pageCount: Int = 1

        override suspend fun page(index: Int): RasterPage? = withContext(io) {
            val sample = SampledDecoder.sampleSizeAtMost(bounds.first, bounds.second, MAX_IMAGE_SIDE)
            SampledDecoder.decodeSampled({ data.openStream(info) }, sample)?.let { RasterPage(it, rotation()) }
        }

        override suspend fun close() = Unit

        private fun rotation(): Int = try {
            data.openStream(info)?.use { stream -> ExifOrientation.degrees(head(stream)) } ?: 0
        } catch (_: IOException) {
            0
        }
    }

    private fun head(stream: InputStream): ByteArray {
        val buffer = ByteArray(ExifOrientation.HEAD_BYTES)
        var filled = 0
        while (filled < buffer.size) {
            val read = stream.read(buffer, filled, buffer.size - filled)
            if (read < 0) break
            filled += read
        }
        return buffer.copyOf(filled)
    }

    private class PdfSource(private val pages: PdfPages) : RasterSource {
        override val pageCount: Int = pages.pageCount

        override suspend fun page(index: Int): RasterPage? = pages.renderLongSide(index, PDF_LONG_SIDE)?.let { RasterPage(it, 0) }

        override suspend fun close() = pages.close()
    }

    companion object {
        /** Largest image area (width times height) that is decoded; anything bigger is refused. */
        const val MAX_PIXELS: Long = 100_000_000L

        /** Both sides of a decoded image are at most this (a photo of 12 MP lands near 2000 by 1500). */
        const val MAX_IMAGE_SIDE: Int = 2560

        /** Longer side of a rendered PDF page, in pixels. */
        const val PDF_LONG_SIDE: Int = 2400
    }
}
