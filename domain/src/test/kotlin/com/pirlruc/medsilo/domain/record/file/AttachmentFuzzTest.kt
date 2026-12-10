package com.pirlruc.medsilo.domain.record.file

import java.util.Random
import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Test

/**
 * Seeded regression run of [AttachmentFuzz]. ClusterFuzzLite calls the companion directly; this
 * class stays on the normal :domain:test run and starts no libFuzzer campaign.
 */
class AttachmentFuzzTest {
    @Test
    fun attachmentParserStaysInsideTheSeed() {
        val raw = System.getenv("FUZZ_ITERATIONS") ?: System.getenv("MEDSILO_FUZZ_ITERATIONS")
        val iterations = raw?.toIntOrNull()?.coerceIn(1, 500) ?: REGRESSION
        val random = Random(SEED)
        repeat(iterations) {
            val body = ByteArray(random.nextInt(MAX_BYTES))
            random.nextBytes(body)
            assertDoesNotThrow { AttachmentFuzz.fuzzerTestOneInput(body) }
        }
        val genuine = Fixtures.seal(Fixtures.plain(300))
        assertDoesNotThrow { AttachmentFuzz.fuzzerTestOneInput(genuine) }
        assertDoesNotThrow { AttachmentFuzz.fuzzerTestOneInput(ByteArray(0)) }
        assertDoesNotThrow { AttachmentFuzz.fuzzerTestOneInput(ByteArray(1)) }
    }

    private companion object {
        const val REGRESSION: Int = 64
        const val MAX_BYTES: Int = 300
        const val SEED: Long = 9191L
    }
}
