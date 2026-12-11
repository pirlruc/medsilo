package com.pirlruc.medsilo.data.ocr

import android.graphics.Bitmap
import com.pirlruc.medsilo.domain.lab.parse.OcrLine
import com.pirlruc.medsilo.domain.lab.parse.OcrPage

/** The seam to a text recogniser. One implementation ships (ML Kit); tests use a fake. */
interface TextRecognizerPort {
    /** A recogniser for one scan. The caller closes it. */
    fun open(): RecognizerSession
}

/** One scan's recogniser. */
interface RecognizerSession {
    /**
     * Takes ownership of [bitmap]. On every outcome (success, failure, a synchronous throw, the caller cancelled before
     * or during) it recycles [bitmap] exactly once and then calls [onRecycled] exactly once. The caller never touches
     * [bitmap] after the call. A late result after cancellation is dropped. Returns the lines in upright coordinates,
     * or null when recognition failed. Never logs.
     */
    suspend fun recognize(bitmap: Bitmap, rotationDegrees: Int, onRecycled: () -> Unit): OcrPage?

    /** Non-blocking. Pending tasks are cancelled through the client's token and still complete. */
    fun close()
}

/** The page of [lines] for a bitmap of [width] by [height] that is shown upright after [rotationDegrees] (90 and 270 swap the sides). */
fun uprightPage(width: Int, height: Int, rotationDegrees: Int, lines: List<OcrLine>): OcrPage =
    if (rotationDegrees % 180 == 0) OcrPage(width, height, lines) else OcrPage(height, width, lines)
