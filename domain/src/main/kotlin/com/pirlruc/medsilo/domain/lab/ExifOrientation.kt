package com.pirlruc.medsilo.domain.lab

/**
 * The clockwise rotation (0, 90, 180, 270) that a JPEG's EXIF orientation tag asks for, read from the first bytes of
 * the file. Hand-written because the framework `ExifInterface` is deprecated by lint and the AndroidX one is not an
 * approved dependency. Bounded and total: every loop advances, every read is range-checked, nothing throws, and
 * anything unexpected (not a JPEG, no EXIF, a mirrored orientation, damaged data) is 0. Never logs.
 */
object ExifOrientation {
    /** How many leading bytes of the file [degrees] needs: an APP1 segment is at most 64 KiB and starts near the front. */
    const val HEAD_BYTES: Int = 65_536 + 16

    private const val MAX_ENTRIES = 512
    private const val TAG_ORIENTATION = 0x0112
    private const val TYPE_SHORT = 3

    /** Rotation for [head], the first bytes of a file. */
    fun degrees(head: ByteArray): Int {
        val segment = if (u8(head, 0) == 0xFF && u8(head, 1) == 0xD8) exifSegment(head) else null
        return segment?.let { orientation(head, it) } ?: 0
    }

    /** The range of the TIFF block inside the first EXIF APP1 segment, or null. */
    private fun exifSegment(b: ByteArray): IntRange? {
        var at = 2
        var found: IntRange? = null
        var scanning = true
        while (scanning && at + 4 <= b.size && u8(b, at) == 0xFF) {
            val marker = u8(b, at + 1)
            val length = u16(b, at + 2, false)
            val step = step(marker, length)
            if (marker == 0xE1 && step != null && isExifHeader(b, at + 4)) {
                found = (at + 10)..minOf(at + 2 + length, b.size)
                scanning = false
            } else if (step == null) {
                scanning = false
            } else {
                at += step
            }
        }
        return found
    }

    /** How far to move past a marker, or null when scanning must stop (image data, end, or a bad length). */
    private fun step(marker: Int, length: Int): Int? = when {
        marker == 0xFF -> 1
        marker == 0x01 || marker in 0xD0..0xD8 -> 2
        marker == 0xDA || marker == 0xD9 || length < 2 -> null
        else -> 2 + length
    }

    private fun isExifHeader(b: ByteArray, at: Int): Boolean =
        at + 6 <= b.size && "Exif".withIndex().all { (i, c) -> u8(b, at + i) == c.code } && u8(b, at + 4) == 0 && u8(b, at + 5) == 0

    private fun orientation(b: ByteArray, tiff: IntRange): Int? {
        val little = byteOrder(b, tiff.first) ?: return null
        return if (u16(b, tiff.first + 2, little) == 0x2A && tiff.last <= b.size) entryRotation(b, tiff, little) else null
    }

    /** True for little-endian (`II`), false for big-endian (`MM`), null for anything else. */
    private fun byteOrder(b: ByteArray, at: Int): Boolean? = when {
        u8(b, at) == 'I'.code && u8(b, at + 1) == 'I'.code -> true
        u8(b, at) == 'M'.code && u8(b, at + 1) == 'M'.code -> false
        else -> null
    }

    private fun entryRotation(b: ByteArray, tiff: IntRange, little: Boolean): Int? {
        val start = tiff.first
        val end = tiff.last
        val ifd = start + u32(b, start + 4, little)
        val count = if (ifd in start..end - 2) u16(b, ifd, little).coerceAtMost(MAX_ENTRIES) else 0
        val entry = (0 until count).map { ifd + 2 + 12 * it }.firstOrNull { it + 12 <= end && u16(b, it, little) == TAG_ORIENTATION }
        val valueAt = entry?.takeIf { u16(b, it + 2, little) == TYPE_SHORT && u32(b, it + 4, little) == 1 }
        return valueAt?.let { rotation(u16(b, it + 8, little)) }
    }

    private fun rotation(orientation: Int): Int = when (orientation) {
        6 -> 90
        3 -> 180
        8 -> 270
        else -> 0
    }

    private fun u8(b: ByteArray, at: Int): Int = if (at in b.indices) b[at].toInt() and 0xFF else -1

    private fun u16(b: ByteArray, at: Int, little: Boolean): Int {
        val first = u8(b, at)
        val second = u8(b, at + 1)
        return if (first < 0 || second < 0) {
            -1
        } else if (little) {
            second shl 8 or first
        } else {
            first shl 8 or second
        }
    }

    private fun u32(b: ByteArray, at: Int, little: Boolean): Int {
        val high = u16(b, if (little) at + 2 else at, little)
        val low = u16(b, if (little) at else at + 2, little)
        return if (high < 0 || low < 0 || high >= 0x8000) -1 else high shl 16 or low
    }
}
