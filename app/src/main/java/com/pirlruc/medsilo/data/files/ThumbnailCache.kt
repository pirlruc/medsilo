package com.pirlruc.medsilo.data.files

import android.graphics.Bitmap
import android.util.LruCache

/**
 * Decoded thumbnails, in memory only and keyed by attachment id. The container clears it on lock and
 * on person switch; a thumbnail is never written to disk.
 */
class ThumbnailCache(maxBytes: Int = DEFAULT_BYTES) {
    private val cache = object : LruCache<String, Bitmap>(maxBytes) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    operator fun get(id: String): Bitmap? = cache.get(id)

    operator fun set(id: String, bitmap: Bitmap) {
        cache.put(id, bitmap)
    }

    fun clear() {
        cache.evictAll()
    }

    private companion object {
        const val DEFAULT_BYTES = 8 * 1024 * 1024
    }
}
