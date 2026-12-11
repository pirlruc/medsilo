package com.pirlruc.medsilo.ui.records

import android.graphics.Bitmap
import com.pirlruc.medsilo.data.files.SampledDecoder
import com.pirlruc.medsilo.data.files.ThumbnailCache
import com.pirlruc.medsilo.domain.record.AttachmentInfo
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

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
