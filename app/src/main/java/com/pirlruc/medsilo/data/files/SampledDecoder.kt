package com.pirlruc.medsilo.data.files

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.IOException
import java.io.InputStream

/**
 * Decodes an image from a stream that can be opened twice: once for the bounds, once with an
 * `inSampleSize` so the decoded bitmap is no larger than needed. Nothing is written to disk.
 */
object SampledDecoder {
    /** Largest power of two that keeps both sides at or above [maxSide] / 2, so the result is near [maxSide]. */
    fun sampleSize(width: Int, height: Int, maxSide: Int): Int {
        var sample = 1
        while (width / (sample * 2) >= maxSide || height / (sample * 2) >= maxSide) sample *= 2
        return sample
    }

    /**
     * Smallest power of two that brings both sides to at most [maxSide]. Unlike [sampleSize], which targets a display
     * and can leave a side near twice [maxSide], this is a hard ceiling (used for recognition input).
     */
    fun sampleSizeAtMost(width: Int, height: Int, maxSide: Int): Int {
        var sample = 1
        while ((width + sample - 1) / sample > maxSide || (height + sample - 1) / sample > maxSide) sample *= 2
        return sample
    }

    /** Width and height from the header only, or null when the stream cannot be opened or is not an image. */
    fun bounds(open: () -> InputStream?): Pair<Int, Int>? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        if (!readWith(open, bounds) || bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        return bounds.outWidth to bounds.outHeight
    }

    /** The image decoded with [sample], or null when the stream cannot be opened or parsed. */
    fun decodeSampled(open: () -> InputStream?, sample: Int): Bitmap? {
        var bitmap: Bitmap? = null
        readWith(open, BitmapFactory.Options().apply { inSampleSize = sample }) { bitmap = it }
        return bitmap
    }

    /** The decoded image, or null when either pass cannot open or parse the stream. */
    fun decode(open: () -> InputStream?, maxSide: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        if (!readWith(open, bounds) || bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val options = BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, maxSide) }
        var bitmap: Bitmap? = null
        readWith(open, options) { bitmap = it }
        return bitmap
    }

    private fun readWith(open: () -> InputStream?, options: BitmapFactory.Options, sink: (Bitmap?) -> Unit = {}): Boolean = try {
        open()?.use { stream -> sink(BitmapFactory.decodeStream(stream, null, options)) } != null
    } catch (_: IOException) {
        false
    }
}
