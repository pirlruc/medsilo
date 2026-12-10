package com.pirlruc.medsilo.ui.records

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.pirlruc.medsilo.data.files.ThumbnailCache
import com.pirlruc.medsilo.domain.record.AttachmentInfo
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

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

/** Thumbnails of image attachments: memory cache first, then a sampled decode on [io]. */
class ThumbnailLoader(
    private val data: RecordsData,
    private val cache: ThumbnailCache,
    private val io: CoroutineDispatcher,
    private val maxSide: Int = THUMB_SIDE,
) {
    suspend fun load(info: AttachmentInfo): Bitmap? {
        if (!info.mediaType.isImage) return null
        cache[info.id]?.let { return it }
        val bitmap = withContext(io) { SampledDecoder.decode({ data.openStream(info) }, maxSide) } ?: return null
        cache[info.id] = bitmap
        return bitmap
    }

    companion object {
        const val THUMB_SIDE: Int = 256
    }
}
