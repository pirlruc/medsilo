package com.pirlruc.medsilo.domain.lab

import java.util.Random
import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * Seeded regression run of [ExifOrientationFuzz]. ClusterFuzzLite calls the companion directly; this class stays on the
 * normal :domain:test run and starts no libFuzzer campaign. Set `FUZZ_ITERATIONS` to run more.
 */
class ExifOrientationFuzzTest {
    private fun iterations(): Int {
        val raw = System.getenv("FUZZ_ITERATIONS") ?: System.getenv("MEDSILO_FUZZ_ITERATIONS")
        return raw?.toIntOrNull()?.coerceIn(1, 5000) ?: REGRESSION
    }

    private fun short(value: Int, little: Boolean): ByteArray {
        val low = value.toByte()
        val high = (value shr 8).toByte()
        return if (little) byteArrayOf(low, high) else byteArrayOf(high, low)
    }

    private fun long(value: Int, little: Boolean): ByteArray = if (little) short(value, true) + short(0, true) else short(0, false) + short(value, false)

    private fun jpeg(orientation: Int, little: Boolean, segmentLength: Int? = null): ByteArray {
        val tiff = (if (little) "II".toByteArray() else "MM".toByteArray()) + short(0x2A, little) + long(8, little) +
            short(1, little) + short(0x0112, little) + short(3, little) + long(1, little) + short(orientation, little) + short(0, little) +
            long(0, little)
        val body = "Exif".toByteArray() + byteArrayOf(0, 0) + tiff
        val length = segmentLength ?: (body.size + 2)
        return byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE1.toByte()) + short(length, false) + body
    }

    @Test
    fun orientationReaderStaysInsideTheSeed() {
        val seeds = buildList {
            for (little in listOf(true, false)) {
                for (orientation in 1..8) add(jpeg(orientation, little))
                add(jpeg(6, little, segmentLength = 0xFFFF))
                add(jpeg(6, little, segmentLength = 0))
                add(jpeg(6, little, segmentLength = 1))
                add(jpeg(6, little).copyOf(20))
                add(jpeg(6, little).copyOf(30))
            }
            add(ByteArray(0))
            add(byteArrayOf(0xFF.toByte(), 0xD8.toByte()))
            add(ByteArray(ExifOrientation.HEAD_BYTES + 100) { 0xFF.toByte() })
            add(byteArrayOf(0xFF.toByte(), 0xD8.toByte()) + ByteArray(ExifOrientation.HEAD_BYTES) { 0xFF.toByte() })
        }
        for (seed in seeds) assertDoesNotThrow { ExifOrientationFuzz.fuzzerTestOneInput(seed) }

        val random = Random(SEED)
        repeat(iterations()) {
            val body = ByteArray(random.nextInt(MAX_BYTES))
            random.nextBytes(body)
            assertDoesNotThrow { ExifOrientationFuzz.fuzzerTestOneInput(byteArrayOf(0xFF.toByte(), 0xD8.toByte()) + body) }
        }
        repeat(iterations()) {
            val mutated = seeds[random.nextInt(seeds.size)].copyOf()
            if (mutated.isNotEmpty()) repeat(1 + random.nextInt(4)) { mutated[random.nextInt(mutated.size)] = random.nextInt().toByte() }
            assertDoesNotThrow { ExifOrientationFuzz.fuzzerTestOneInput(mutated) }
        }
    }

    @Test
    fun seedsReadTheirOrientation() {
        val expected = mapOf(1 to 0, 3 to 180, 6 to 90, 8 to 270, 2 to 0)
        for (little in listOf(true, false)) {
            for ((orientation, degrees) in expected) assertEquals(degrees, ExifOrientation.degrees(jpeg(orientation, little)))
        }
    }

    private companion object {
        const val REGRESSION: Int = 64
        const val MAX_BYTES: Int = 600
        const val SEED: Long = 4243L
    }
}
