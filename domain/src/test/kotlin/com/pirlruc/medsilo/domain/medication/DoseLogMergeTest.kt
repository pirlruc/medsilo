package com.pirlruc.medsilo.domain.medication

import com.pirlruc.medsilo.domain.medication.MedFixtures.log
import com.pirlruc.medsilo.domain.reminder.ReminderFixtures
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class DoseLogMergeTest {
    private fun v(at: Long, id: String = "a") = LogVersion(at, id)

    @Test
    fun decisionFollowsTheLoggedAtThenIdOrder() {
        assertEquals(MergeDecision.INSERT, DoseLogMerge.decide(null, v(5)))
        assertEquals(MergeDecision.REPLACE, DoseLogMerge.decide(v(5), v(6)))
        assertEquals(MergeDecision.IGNORE, DoseLogMerge.decide(v(6), v(5)))
        assertEquals(MergeDecision.IGNORE, DoseLogMerge.decide(v(5, "b"), v(5, "b")))
        assertEquals(MergeDecision.REPLACE, DoseLogMerge.decide(v(5, "a"), v(5, "b")))
        assertEquals(MergeDecision.IGNORE, DoseLogMerge.decide(v(5, "b"), v(5, "a")))
    }

    private fun permutations(items: List<DoseLog>): List<List<DoseLog>> = if (items.size <= 1) listOf(items) else items.indices.flatMap { i -> permutations(items - items[i]).map { listOf(items[i]) + it } }

    @Test
    fun threeActionsReplayedTwiceInAnyOrderLeaveOneRow() {
        val a = log(id = ReminderFixtures.uuid(0xb1), loggedAt = 100, outcome = DoseOutcome.TAKEN)
        val b = log(id = ReminderFixtures.uuid(0xb2), loggedAt = 200, outcome = DoseOutcome.SKIPPED)
        val c = log(id = ReminderFixtures.uuid(0xb3), loggedAt = 200, outcome = DoseOutcome.TAKEN)
        val finals = permutations(listOf(a, b, c)).flatMap { order ->
            listOf(order + order, order + order.reversed(), order + order.shuffled(java.util.Random(7))).map { replay ->
                replay.fold(emptyMap<DoseSlot, DoseLog>(), DoseLogMerge::apply)
            }
        }
        assertEquals(1, finals.map { it.values.single().id }.toSet().size)
        assertEquals(c.id, finals.first().values.single().id)
        assertEquals(setOf(a.slot), finals.flatMap { it.keys }.toSet())
    }

    @Test
    fun anyOrderAndRepeatOfRandomWritesConverges() {
        runBlocking {
            checkAll(Arb.list(Arb.long(0L..5L), 1..6), Arb.int(0..1000)) { times, seed ->
                val rows = times.mapIndexed { i, at -> log(id = ReminderFixtures.uuid(0xb00 + i), loggedAt = at) }
                val expected = rows.maxWith(compareBy({ it.loggedAtMs }, { it.id })).id
                val shuffled = rows.shuffled(java.util.Random(seed.toLong()))
                val result = (shuffled + shuffled + rows).fold(emptyMap<DoseSlot, DoseLog>(), DoseLogMerge::apply)
                assertEquals(expected, result.values.single().id)
            }
        }
    }

    @Test
    fun differentSlotsKeepTheirOwnRows() {
        val a = log(id = ReminderFixtures.uuid(0xb1))
        val b = a.copy(id = ReminderFixtures.uuid(0xb2), slot = a.slot.copy(minute = 600), loggedAtMs = 1)
        val rows = listOf(a, b).fold(emptyMap<DoseSlot, DoseLog>(), DoseLogMerge::apply)
        assertEquals(2, rows.size)
    }
}
