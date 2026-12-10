package com.pirlruc.medsilo.ui.records

import android.graphics.Bitmap
import android.graphics.Point
import android.graphics.pdf.PdfRenderer
import java.io.IOException
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

/**
 * Robolectric has no pdfium. This shadow stands in for the native side of [PdfRenderer] so the
 * wrapper's page path runs on the JVM: a document has [pages] pages of 200 x 300 points, rendering
 * draws nothing, and [failure] makes opening throw.
 */
@Implements(PdfRenderer::class)
class ShadowPdfRenderer {
    companion object {
        var pages = 2
        var failure: Exception? = null
        var rendered = 0
        var closed = 0

        fun reset() {
            pages = 2
            failure = null
            rendered = 0
            closed = 0
        }

        @JvmStatic
        @Implementation
        @Throws(IOException::class)
        fun nativeCreate(fd: Int, size: Long): Long {
            failure?.let { throw it }
            return 1L
        }

        @JvmStatic
        @Implementation
        fun nativeClose(documentPtr: Long) {
            closed += 1
        }

        @JvmStatic
        @Implementation
        fun nativeGetPageCount(documentPtr: Long): Int = pages

        @JvmStatic
        @Implementation
        fun nativeScaleForPrinting(documentPtr: Long): Boolean = false

        @JvmStatic
        @Implementation
        fun nativeRenderPage(
            documentPtr: Long,
            pagePtr: Long,
            bitmap: Bitmap,
            clipLeft: Int,
            clipTop: Int,
            clipRight: Int,
            clipBottom: Int,
            transformPtr: Long,
            renderMode: Int,
        ) {
            rendered += 1
        }

        @JvmStatic
        @Implementation
        fun nativeOpenPageAndGetSize(documentPtr: Long, pageIndex: Int, outSize: Point): Long {
            outSize.set(200, 300)
            return 2L
        }

        @JvmStatic
        @Implementation
        fun nativeClosePage(pagePtr: Long) = Unit
    }
}
