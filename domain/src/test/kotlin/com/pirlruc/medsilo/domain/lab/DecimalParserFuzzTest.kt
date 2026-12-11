package com.pirlruc.medsilo.domain.lab

import java.util.Random
import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Test

/** Seeded regression run of [DecimalParserFuzz]; see [LabReportFuzzTest]. */
class DecimalParserFuzzTest {
    private fun iterations(): Int {
        val raw = System.getenv("FUZZ_ITERATIONS") ?: System.getenv("MEDSILO_FUZZ_ITERATIONS")
        return raw?.toIntOrNull()?.coerceIn(1, 500) ?: REGRESSION
    }

    @Test
    fun numberScannerStaysInsideTheSeed() {
        val random = Random(SEED)
        repeat(iterations()) {
            val body = ByteArray(random.nextInt(MAX_BYTES))
            random.nextBytes(body)
            assertDoesNotThrow { DecimalParserFuzz.fuzzerTestOneInput(body) }
        }
        for (text in listOf("1,5", "1.234,56", "250.000", "1E+999999999", "9".repeat(200))) {
            assertDoesNotThrow { DecimalParserFuzz.fuzzerTestOneInput(byteArrayOf(1) + text.toByteArray()) }
        }
        assertDoesNotThrow { DecimalParserFuzz.fuzzerTestOneInput(ByteArray(0)) }
    }

    private companion object {
        const val REGRESSION: Int = 64
        const val MAX_BYTES: Int = 400
        const val SEED: Long = 4243L
    }
}
