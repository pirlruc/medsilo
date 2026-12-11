package com.pirlruc.medsilo.domain.reminder

import java.io.File
import java.util.Random
import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Seeded regression run of [ReminderCodecFuzz] and [ReminderUriFuzz] over the synthetic seeds in
 * `fixtures/synthetic/medication` and byte-level mutations of them. ClusterFuzzLite calls the companions directly; this
 * class stays on the normal :domain:test run and starts no libFuzzer campaign.
 */
class ReminderFuzzTest {
    private val seeds: List<ByteArray> = File("../fixtures/synthetic/medication").listFiles().orEmpty().sortedBy { it.name }.map { it.readBytes() }

    private fun run(body: ByteArray) {
        assertDoesNotThrow { ReminderCodecFuzz.fuzzerTestOneInput(body) }
        assertDoesNotThrow { ReminderUriFuzz.fuzzerTestOneInput(body) }
    }

    @Test
    fun seedsPassTheTargets() {
        assertTrue(seeds.size >= 10)
        seeds.forEach(::run)
    }

    @Test
    fun seedsDecodeTheWayTheyAreMeantTo() {
        val rules = RulesCodec.decode(File("../fixtures/synthetic/medication/rules-two-people.txt").readText())
        assertTrue(rules is CodecResult.Ok && rules.skipped == 0 && rules.value.persons.size == 2)
        val ledger = LedgerCodec.decode(File("../fixtures/synthetic/medication/ledger-busy.txt").readText())
        assertTrue(ledger is CodecResult.Ok && ledger.skipped == 0 && ledger.value.fired.size == 2)
        val queue = QueueCodec.decode(File("../fixtures/synthetic/medication/queue-two.txt").readText())
        assertTrue(queue is CodecResult.Ok && queue.skipped == 0 && queue.value.items.size == 2)
        assertTrue(ReminderUris.parse(File("../fixtures/synthetic/medication/uri-action.txt").readText()) is ReminderUri.Action)
        assertTrue(ReminderUris.parse(File("../fixtures/synthetic/medication/uri-open.txt").readText()) is ReminderUri.Open)
    }

    @Test
    fun mutatedSeedsAndRandomBytesNeverThrow() {
        val raw = System.getenv("FUZZ_ITERATIONS") ?: System.getenv("MEDSILO_FUZZ_ITERATIONS")
        val iterations = raw?.toIntOrNull()?.coerceIn(1, 500) ?: REGRESSION
        val random = Random(SEED)
        repeat(iterations) {
            val seed = seeds[random.nextInt(seeds.size)].copyOf()
            repeat(1 + random.nextInt(MAX_FLIPS)) { if (seed.isNotEmpty()) seed[random.nextInt(seed.size)] = random.nextInt(256).toByte() }
            run(seed)
            val noise = ByteArray(random.nextInt(MAX_BYTES))
            random.nextBytes(noise)
            run(noise)
        }
        listOf("", "\n", "rem.rules.v1", "rem.ledger.v1\nT|", "rem.queue.v1\nQ", "medsilo-open://", "‮|a|b").forEach { run(it.toByteArray()) }
    }

    private companion object {
        const val REGRESSION: Int = 200
        const val MAX_BYTES: Int = 180
        const val MAX_FLIPS: Int = 6
        const val SEED: Long = 4243L
    }
}
