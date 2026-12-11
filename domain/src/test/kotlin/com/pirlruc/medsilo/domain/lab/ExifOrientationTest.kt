package com.pirlruc.medsilo.domain.lab

import io.kotest.property.Arb
import io.kotest.property.arbitrary.byte
import io.kotest.property.arbitrary.byteArray
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ExifOrientationTest {
    private val soi = byteArrayOf(0xFF.toByte(), 0xD8.toByte())

    private fun u16(value: Int, little: Boolean): ByteArray = if (little) byteArrayOf(value.toByte(), (value shr 8).toByte()) else byteArrayOf((value shr 8).toByte(), value.toByte())

    private fun u32(value: Int, little: Boolean): ByteArray = if (little) u16(value, true) + u16(0, true) else u16(0, false) + u16(value, false)

    /** A TIFF block with one entry; [tag], [type] and [count] can be bent to build bad cases. */
    private fun tiff(orientation: Int, little: Boolean = false, tag: Int = 0x0112, type: Int = 3, count: Int = 1, ifd: Int = 8, magic: Int = 0x2A): ByteArray = (if (little) "II" else "MM").toByteArray() + u16(magic, little) + u32(ifd, little) +
        u16(1, little) + u16(tag, little) + u16(type, little) + u32(count, little) + u16(orientation, little) + u16(0, little) + u32(0, little)

    private fun app1(tiff: ByteArray, header: ByteArray = "Exif".toByteArray() + byteArrayOf(0, 0)): ByteArray {
        val payload = header + tiff
        return byteArrayOf(0xFF.toByte(), 0xE1.toByte()) + u16(payload.size + 2, false) + payload
    }

    private fun jpeg(vararg segments: ByteArray): ByteArray = soi + segments.fold(ByteArray(0)) { a, b -> a + b } + byteArrayOf(0xFF.toByte(), 0xDA.toByte(), 0, 2)

    @Test
    fun readsEveryRotationInBothByteOrders() {
        for (little in listOf(false, true)) {
            assertEquals(90, ExifOrientation.degrees(jpeg(app1(tiff(6, little)))))
            assertEquals(180, ExifOrientation.degrees(jpeg(app1(tiff(3, little)))))
            assertEquals(270, ExifOrientation.degrees(jpeg(app1(tiff(8, little)))))
            assertEquals(0, ExifOrientation.degrees(jpeg(app1(tiff(1, little)))))
            assertEquals(0, ExifOrientation.degrees(jpeg(app1(tiff(5, little)))))
        }
    }

    @Test
    fun skipsOtherSegmentsFillBytesAndStandaloneMarkers() {
        val app0 = byteArrayOf(0xFF.toByte(), 0xE0.toByte(), 0, 4, 1, 2)
        val standalone = byteArrayOf(0xFF.toByte(), 0xD1.toByte())
        val fill = byteArrayOf(0xFF.toByte())
        assertEquals(90, ExifOrientation.degrees(jpeg(app0, standalone, fill, app1(tiff(6)))))
        assertEquals(90, ExifOrientation.degrees(jpeg(byteArrayOf(0xFF.toByte(), 0x01.toByte()), app1(tiff(6)))))
    }

    @Test
    fun anythingUnexpectedIsZero() {
        assertEquals(0, ExifOrientation.degrees(ByteArray(0)))
        assertEquals(0, ExifOrientation.degrees(byteArrayOf(1, 2, 3, 4, 5, 6)))
        assertEquals(0, ExifOrientation.degrees(soi))
        assertEquals(0, ExifOrientation.degrees(soi + byteArrayOf(0, 0, 0, 0)))
        assertEquals(0, ExifOrientation.degrees(jpeg(app1(tiff(6), header = "Exiv".toByteArray() + byteArrayOf(0, 0)))))
        assertEquals(0, ExifOrientation.degrees(jpeg(app1(tiff(6), header = "Exif".toByteArray() + byteArrayOf(0, 1)))))
        assertEquals(0, ExifOrientation.degrees(jpeg(app1(tiff(6, tag = 0x0111)))))
        assertEquals(0, ExifOrientation.degrees(jpeg(app1(tiff(6, type = 4)))))
        assertEquals(0, ExifOrientation.degrees(jpeg(app1(tiff(6, count = 2)))))
        assertEquals(0, ExifOrientation.degrees(jpeg(app1(tiff(6, magic = 0x2B)))))
        assertEquals(0, ExifOrientation.degrees(jpeg(app1(tiff(6, ifd = 4000)))))
        assertEquals(0, ExifOrientation.degrees(jpeg(app1(tiff(6, ifd = 0x7FFFFFFF)))))
        assertEquals(0, ExifOrientation.degrees(jpeg(app1("XX".toByteArray() + tiff(6)))))
        assertEquals(0, ExifOrientation.degrees(jpeg(byteArrayOf(0xFF.toByte(), 0xE0.toByte(), 0, 1), app1(tiff(6)))))
        assertEquals(0, ExifOrientation.degrees(soi + byteArrayOf(0xFF.toByte(), 0xD9.toByte(), 0, 0) + app1(tiff(6))))
    }

    @Test
    fun aTruncatedFileIsNeverMisread() {
        val full = jpeg(app1(tiff(6)))
        assertEquals(90, ExifOrientation.degrees(full))
        for (length in full.indices) {
            assertEquals(true, ExifOrientation.degrees(full.copyOf(length)) in listOf(0, 90))
        }
        assertEquals(0, ExifOrientation.degrees(full.copyOf(20)))
    }

    @Test
    fun randomBytesNeverThrowAndStayInRange() = runBlocking {
        checkAll(300, Arb.byteArray(Arb.int(0, 200), Arb.byte())) { bytes ->
            val withHeader = soi + byteArrayOf(0xFF.toByte(), 0xE1.toByte(), 0, 100) + "Exif".toByteArray() + byteArrayOf(0, 0) + bytes
            for (input in listOf(bytes, withHeader)) {
                assertEquals(true, ExifOrientation.degrees(input) in listOf(0, 90, 180, 270))
            }
        }
    }
}
