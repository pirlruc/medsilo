package com.pirlruc.medsilo.data.files

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.core.graphics.createBitmap
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/** An open PDF that renders one page at a time. Close it to release the descriptor. */
interface PdfPages {
    val pageCount: Int

    /** Page [index] scaled to [widthPx], or null when it cannot be rendered. */
    suspend fun render(index: Int, widthPx: Int): Bitmap?

    /** Page [index] on a white background, scaled so its longer side is [longSidePx], or null when it cannot be rendered. */
    suspend fun renderLongSide(index: Int, longSidePx: Int): Bitmap?

    suspend fun close()
}

/**
 * [PdfRenderer] is not thread-safe, so every call runs on [dispatcher], which must be single-threaded
 * (`limitedParallelism(1)`). The renderer owns and closes the descriptor.
 */
class PdfRendererPages private constructor(private val renderer: PdfRenderer, private val dispatcher: CoroutineDispatcher) : PdfPages {
    private var closed = false

    override val pageCount: Int = renderer.pageCount

    override suspend fun render(index: Int, widthPx: Int): Bitmap? = withContext(dispatcher) {
        if (closed || index !in 0 until pageCount) return@withContext null
        renderer.openPage(index).use { page ->
            val width = widthPx.coerceIn(1, MAX_WIDTH)
            val height = (width.toLong() * page.height / page.width.coerceAtLeast(1)).toInt().coerceIn(1, MAX_WIDTH * 2)
            createBitmap(width, height).also { bitmap ->
                bitmap.eraseColor(Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            }
        }
    }

    override suspend fun renderLongSide(index: Int, longSidePx: Int): Bitmap? = withContext(dispatcher) {
        if (closed || index !in 0 until pageCount) return@withContext null
        renderer.openPage(index).use { page ->
            val long = longSidePx.coerceIn(1, MAX_LONG_SIDE).toLong()
            val pageWidth = page.width.coerceAtLeast(1)
            val pageHeight = page.height.coerceAtLeast(1)
            val longer = maxOf(pageWidth, pageHeight)
            val width = (pageWidth * long / longer).toInt().coerceIn(1, MAX_LONG_SIDE)
            val height = (pageHeight * long / longer).toInt().coerceIn(1, MAX_LONG_SIDE)
            createBitmap(width, height).also { bitmap ->
                bitmap.eraseColor(Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            }
        }
    }

    override suspend fun close() = withContext(dispatcher) {
        if (!closed) {
            closed = true
            renderer.close()
        }
    }

    companion object {
        private const val MAX_WIDTH = 2048
        private const val MAX_LONG_SIDE = 2560

        /** Open [descriptor] on [dispatcher]; the descriptor is closed when this fails. */
        suspend fun open(descriptor: ParcelFileDescriptor, dispatcher: CoroutineDispatcher): PdfPages? = withContext(dispatcher) {
            try {
                PdfRendererPages(PdfRenderer(descriptor), dispatcher)
            } catch (_: IOException) {
                descriptor.close()
                null
            } catch (_: SecurityException) {
                // Password-protected PDFs are not supported.
                descriptor.close()
                null
            }
        }
    }
}
