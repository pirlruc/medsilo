package com.pirlruc.medsilo.domain.lab

/**
 * Jazzer entry for the JPEG EXIF orientation reader, which parses the head of a camera or gallery file and is hostile by
 * default (APP-PARSE-001). Whatever the bytes, reading may not throw, must answer a valid rotation, may not depend on
 * bytes past the head it was given, and must finish quickly.
 */
class ExifOrientationFuzz {
    companion object {
        private const val BOUND_NANOS = 10_000_000_000L
        private val rotations = setOf(0, 90, 180, 270)

        @JvmStatic
        fun fuzzerTestOneInput(data: ByteArray) {
            val head = data.copyOf(minOf(data.size, ExifOrientation.HEAD_BYTES))
            val started = System.nanoTime()
            val degrees = ExifOrientation.degrees(head)
            check(degrees in rotations) { "not a rotation: $degrees" }
            check(ExifOrientation.degrees(head.copyOf()) == degrees) { "answer is not stable" }
            check(System.nanoTime() - started < BOUND_NANOS) { "read took too long" }
        }
    }
}
