package com.pirlruc.medsilo.domain.reading.csv

import java.util.Random
import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Test

/**
 * Seeded regression run of [ReadingCsvFuzz]. ClusterFuzzLite calls the companion directly; this class stays on the
 * normal :domain:test run and starts no libFuzzer campaign. Set `FUZZ_ITERATIONS` to run more.
 */
class ReadingCsvFuzzTest {
    private fun iterations(): Int {
        val raw = System.getenv("FUZZ_ITERATIONS") ?: System.getenv("MEDSILO_FUZZ_ITERATIONS")
        return raw?.toIntOrNull()?.coerceIn(1, 500) ?: REGRESSION
    }

    private fun fixtureBytes(
        name: String,
        flags: Int,
    ): ByteArray = byteArrayOf(flags.toByte()) + CsvFixtures.text(name).toByteArray()

    @Test
    fun csvParserStaysInsideTheSeed() {
        val random = Random(SEED)
        repeat(iterations()) {
            val body = ByteArray(random.nextInt(MAX_BYTES))
            random.nextBytes(body)
            assertDoesNotThrow { ReadingCsvFuzz.fuzzerTestOneInput(body) }
        }
        val words = listOf("Date Time", "Glucose", "mg/dL", "mmol/L", "2026-12-01 07:30", "13/12/2026", "5,6", "6.500", "HI", "\"", ";", ",", "\t", "\n", "Record Type", "Device Timestamp")
        repeat(iterations()) {
            val text = (0 until random.nextInt(MAX_WORDS)).joinToString("") { words[random.nextInt(words.size)] + if (random.nextBoolean()) "," else "\n" }
            assertDoesNotThrow { ReadingCsvFuzz.fuzzerTestOneInput(byteArrayOf(random.nextInt().toByte()) + text.toByteArray()) }
        }
        for (name in FIXTURES) {
            for (flags in listOf(0, 1, 2 + 4, 1 + 8)) {
                assertDoesNotThrow { ReadingCsvFuzz.fuzzerTestOneInput(fixtureBytes(name, flags)) }
            }
        }
        assertDoesNotThrow { ReadingCsvFuzz.fuzzerTestOneInput(ByteArray(0)) }
        assertDoesNotThrow { ReadingCsvFuzz.fuzzerTestOneInput(ByteArray(1)) }
    }

    private companion object {
        const val REGRESSION: Int = 64
        const val MAX_BYTES: Int = 400
        const val MAX_WORDS: Int = 40
        const val SEED: Long = 4244L
        val FIXTURES =
            listOf(
                "libreview-mgdl-dayfirst.csv",
                "libreview-mmol-monthfirst-ampm.csv",
                "meter-semicolon-decimal-comma.csv",
                "meter-no-unit.csv",
                "meter-ambiguous-date.csv",
                "meter-hi-lo.csv",
                "hostile-quotes.csv",
            )
    }
}
