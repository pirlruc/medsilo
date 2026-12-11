package com.pirlruc.medsilo.domain.reminder

import com.pirlruc.medsilo.domain.medication.DoseOutcome
import com.pirlruc.medsilo.domain.medication.DoseSlot
import com.pirlruc.medsilo.domain.medication.MedFixtures
import com.pirlruc.medsilo.domain.reminder.ReminderFixtures.ALIAS
import com.pirlruc.medsilo.domain.reminder.ReminderFixtures.ALIAS2
import com.pirlruc.medsilo.domain.reminder.ReminderFixtures.PID
import com.pirlruc.medsilo.domain.reminder.ReminderFixtures.dose
import com.pirlruc.medsilo.domain.reminder.ReminderFixtures.rule
import com.pirlruc.medsilo.domain.reminder.ReminderFixtures.slot
import com.pirlruc.medsilo.domain.reminder.ReminderFixtures.uuid
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ReminderCodecTest {
    private fun <T> ok(result: CodecResult<T>): CodecResult.Ok<T> = result as CodecResult.Ok<T>

    private val s1 = "S|${uuid(0xa1)}|${MedFixtures.MED}|D|19000|-|480,1200"

    @Test
    fun rulesRoundTrip() {
        val text = RulesCodec.encode(ReminderFixtures.rules())
        assertTrue(text.startsWith("rem.rules.v1\n"))
        val back = ok(RulesCodec.decode(text))
        assertEquals(ReminderFixtures.rules(), back.value)
        assertEquals(0, back.skipped)
        assertEquals(text, RulesCodec.encode(back.value))
    }

    @Test
    fun missingAndUnreadableText() {
        assertEquals(ReminderRules(emptyList()), ok(RulesCodec.decode(null)).value)
        assertEquals(ReminderRules(emptyList()), ok(RulesCodec.decode("  \n")).value)
        assertEquals(CodecResult.Unreadable, RulesCodec.decode("rem.rules.v2\nP|$ALIAS|$PID"))
        assertEquals(CodecResult.Unreadable, RulesCodec.decode("garbage"))
        assertEquals(CodecResult.Unreadable, RulesCodec.decode("rem.rules.v1\n" + "x".repeat(ReminderLimits.MAX_CHARS)))
        assertEquals(CodecResult.Unreadable, LedgerCodec.decode("rem.rules.v1\n"))
        assertEquals(CodecResult.Unreadable, QueueCodec.decode("nope"))
    }

    @Test
    fun badRuleLinesUnderAPersonAreSkippedAndCounted() {
        val med = MedFixtures.MED
        val bad = listOf(
            s1,
            "S|x|$med|D|19000|-|480",
            "S|${uuid(0xa2)}|$med|W0|19000|-|480",
            "S|${uuid(0xa2)}|$med|W128|19000|-|480",
            "S|${uuid(0xa2)}|$med|N1:5|19000|-|480",
            "S|${uuid(0xa2)}|$med|N2|19000|-|480",
            "S|${uuid(0xa2)}|$med|Q|19000|-|480",
            "S|${uuid(0xa2)}|$med|D|19000|abc|480",
            "S|${uuid(0xa2)}|$med|D|-5|-|480",
            "S|${uuid(0xa2)}|$med|D|19000|-|600,480",
            "S|${uuid(0xa2)}|$med|D|19000|-|",
            "S|${uuid(0xa2)}|$med|D|19000|18000|480",
            "S|${uuid(0xa2)}|$med|D|19000|-|480|extra",
            "R|$med", "R|nope|5", "R|$med|-1",
            "E|${uuid(0xa1)}|5", "E|nope|5|5", "E|${uuid(0xa1)}|5|1440",
            "Z|1", "", "S",
        ).filter { it.isNotEmpty() }
        val text = "rem.rules.v1\nP|$ALIAS|$PID\n$s1\n" + bad.joinToString("\n")
        val result = ok(RulesCodec.decode(text))
        assertEquals(1, result.value.persons.size)
        assertEquals(listOf(uuid(0xa1)), result.value.persons[0].schedules.map { it.id })
        assertEquals(emptyList<RefillInstant>(), result.value.persons[0].refills)
        assertEquals(bad.size, result.skipped)
    }

    @Test
    fun lineBeforeAPersonAndDuplicateOrInvalidAliasesAreSkipped() {
        val text = "rem.rules.v1\n$s1\nP|$ALIAS|$PID\nP|$ALIAS|$PID\n$s1\nP|UPPER|$PID\nP|\nP|a|b|c\nP|${"a".repeat(33)}|$PID\nP|$ALIAS2|bad id\nP|$ALIAS2|${"x".repeat(17)}\nP|$ALIAS2\n$s1"
        val result = ok(RulesCodec.decode(text))
        assertEquals(listOf(ALIAS), result.value.persons.map { it.alias })
        assertEquals(0, result.value.persons[0].schedules.size)
        assertEquals(11, result.skipped)
    }

    @Test
    fun rulesCapsAreEnforcedOnDecodeAndEncode() {
        val many = (1..ReminderLimits.MAX_SCHEDULES + 5).joinToString("\n") { "S|${uuid(0x1000 + it)}|${MedFixtures.MED}|D|19000|-|480" }
        val decoded = ok(RulesCodec.decode("rem.rules.v1\nP|$ALIAS|$PID\n$many"))
        assertEquals(ReminderLimits.MAX_SCHEDULES, decoded.value.persons[0].schedules.size)
        assertEquals(5, decoded.skipped)
        val refills = (1..ReminderLimits.MAX_REFILLS + 2).joinToString("\n") { "R|${MedFixtures.MED}|$it" }
        assertEquals(ReminderLimits.MAX_REFILLS, ok(RulesCodec.decode("rem.rules.v1\nP|$ALIAS|$PID\n$refills")).value.persons[0].refills.size)
        val early = (1..ReminderLimits.MAX_EARLY + 2).joinToString("\n") { "E|${uuid(0xa1)}|$it|480" }
        assertEquals(ReminderLimits.MAX_EARLY, ok(RulesCodec.decode("rem.rules.v1\nP|$ALIAS|$PID\n$early")).value.persons[0].early.size)
        val persons = (1..ReminderLimits.MAX_PERSONS + 2).joinToString("\n") { "P|%032x|$PID".format(it) }
        assertEquals(ReminderLimits.MAX_PERSONS, ok(RulesCodec.decode("rem.rules.v1\n$persons")).value.persons.size)
        val big = ReminderRules(
            (1..ReminderLimits.MAX_PERSONS + 2).map { p ->
                PersonRules(
                    "%032x".format(p),
                    PID,
                    (1..ReminderLimits.MAX_SCHEDULES + 2).map { rule(it) },
                    (1..ReminderLimits.MAX_REFILLS + 2).map { RefillInstant(MedFixtures.MED, it.toLong()) },
                    (1..ReminderLimits.MAX_EARLY + 2).map { slot(1, it.toLong(), 0) }.toSet(),
                )
            },
        )
        val again = ok(RulesCodec.decode(RulesCodec.encode(big)))
        assertEquals(0, again.skipped)
        assertEquals(ReminderLimits.MAX_PERSONS, again.value.persons.size)
        assertEquals(ReminderLimits.MAX_SCHEDULES, again.value.persons[0].schedules.size)
    }

    @Test
    fun encodeDropsWhatDecodeWouldReject() {
        val rules = ReminderRules(
            listOf(
                PersonRules("NOT-HEX", PID, emptyList(), emptyList(), emptySet()),
                PersonRules(ALIAS, PID, listOf(rule(1), rule(1), rule(2, times = emptyList())), listOf(RefillInstant("x", 1), RefillInstant(MedFixtures.MED, -1)), setOf(DoseSlot("x", 1, 1))),
                PersonRules(ALIAS, PID, emptyList(), emptyList(), emptySet()),
            ),
        )
        val back = ok(RulesCodec.decode(RulesCodec.encode(rules)))
        assertEquals(0, back.skipped)
        assertEquals(1, back.value.persons.size)
        assertEquals(1, back.value.persons[0].schedules.size)
        assertEquals(emptyList<RefillInstant>(), back.value.persons[0].refills)
        assertEquals(emptySet<DoseSlot>(), back.value.persons[0].early)
    }

    @Test
    fun ledgerRoundTripAndBadLines() {
        val text = LedgerCodec.encode(ReminderFixtures.ledger())
        val back = ok(LedgerCodec.decode(text))
        assertEquals(ReminderFixtures.ledger(), back.value)
        assertEquals(0, back.skipped)
        assertEquals(ReminderLedger(), ok(LedgerCodec.decode(null)).value)
        val bad = listOf(
            "T|x", "T", "T|-1", "F|x|1|1", "F|${uuid(0xa1)}|1", "F|${uuid(0xa1)}|1|1440", "A|${uuid(0xa1)}|-1|0",
            "Z|${uuid(0xa1)}|1|1|5|4", "Z|${uuid(0xa1)}|1|1|x|1", "Z|${uuid(0xa1)}|1|1|5", "Z|bad|1|1|5|1",
            "X|UP|${MedFixtures.MED}|5", "X|$ALIAS|nope|5", "X|$ALIAS|${MedFixtures.MED}|-5", "X|$ALIAS|${MedFixtures.MED}",
            "Q|1", "F|${uuid(0xa1)}|1|1|extra",
        )
        val skipped = ok(LedgerCodec.decode("rem.ledger.v1\n" + bad.joinToString("\n")))
        assertEquals(bad.size, skipped.skipped)
        assertEquals(ReminderLedger(), skipped.value)
        val dupSnooze = "Z|${uuid(0xa1)}|1|1|5|1\nZ|${uuid(0xa1)}|1|1|6|2"
        val dup = ok(LedgerCodec.decode("rem.ledger.v1\n$dupSnooze"))
        assertEquals(1, dup.skipped)
        assertEquals(1, dup.value.snoozes.size)
    }

    @Test
    fun ledgerCapsAreEnforced() {
        val fired = (1..ReminderLimits.MAX_FIRED + 3).map { slot(1, it.toLong(), 0) }.toSet()
        val snoozes = (1..ReminderLimits.MAX_SNOOZES + 3).associate { slot(1, it.toLong(), 0) to Snooze(null, 1) }
        val sent = (1..ReminderLimits.MAX_REFILL_SENT + 3).map { RefillKey(ALIAS, MedFixtures.MED, it.toLong()) }.toSet()
        val armed = (1..ReminderLimits.MAX_ARMED + 3).map { slot(2, it.toLong(), 0) }.toSet()
        val back = ok(LedgerCodec.decode(LedgerCodec.encode(ReminderLedger(fired, snoozes, sent, armed, Long.MAX_VALUE)))).value
        assertEquals(ReminderLimits.MAX_FIRED, back.fired.size)
        assertEquals(ReminderLimits.MAX_SNOOZES, back.snoozes.size)
        assertEquals(ReminderLimits.MAX_REFILL_SENT, back.refillSent.size)
        assertEquals(ReminderLimits.MAX_ARMED, back.armed.size)
        assertEquals(ReminderLimits.MAX_MS, back.lastEvaluatedMs)
        val text = "rem.ledger.v1\n" + (1..ReminderLimits.MAX_FIRED + 2).joinToString("\n") { "F|${uuid(0xa1)}|$it|0" } + "\n" +
            (1..ReminderLimits.MAX_ARMED + 2).joinToString("\n") { "A|${uuid(0xa1)}|$it|0" } + "\n" +
            (1..ReminderLimits.MAX_SNOOZES + 2).joinToString("\n") { "Z|${uuid(0xa1)}|$it|0|-|0" } + "\n" +
            (1..ReminderLimits.MAX_REFILL_SENT + 2).joinToString("\n") { "X|$ALIAS|${MedFixtures.MED}|$it" }
        val capped = ok(LedgerCodec.decode(text))
        assertEquals(8, capped.skipped)
        assertEquals(ReminderLimits.MAX_FIRED, capped.value.fired.size)
        assertEquals(ReminderLimits.MAX_REFILL_SENT, capped.value.refillSent.size)
        val invalid = ReminderLedger(
            fired = setOf(DoseSlot("x", 1, 1)),
            snoozes = mapOf(slot() to Snooze(5, 9), DoseSlot("x", 1, 1) to Snooze(null, 0)),
            refillSent = setOf(RefillKey("BAD", MedFixtures.MED, 1)),
            armed = setOf(DoseSlot("x", 1, 1)),
        )
        assertEquals(ReminderLedger(), ok(LedgerCodec.decode(LedgerCodec.encode(invalid))).value)
    }

    @Test
    fun queueRoundTripAndBadLines() {
        val queue = PendingQueue(listOf(dose(1), dose(2, DoseOutcome.SKIPPED)))
        val back = ok(QueueCodec.decode(QueueCodec.encode(queue)))
        assertEquals(queue, back.value)
        assertEquals(PendingQueue(), ok(QueueCodec.decode(null)).value)
        val good = QueueCodec.encode(PendingQueue(listOf(dose(1)))).lines()[1]
        val fields = good.split('|')
        fun with(index: Int, value: String) = fields.mapIndexed { i, f -> if (i == index) value else f }.joinToString("|")
        val bad = listOf(
            with(0, "X"), with(1, "nope"), with(2, "UP"), with(3, "nope"), with(4, "nope"), with(5, "-1"), with(6, "1440"), with(7, "Z"),
            with(8, "x"), with(9, "Mars/Base"), with(10, "-1"), "$good|extra", "Q",
        )
        val skipped = ok(QueueCodec.decode("rem.queue.v1\n" + bad.joinToString("\n") + "\n$good\n$good"))
        assertEquals(bad.size + 1, skipped.skipped)
        assertEquals(1, skipped.value.items.size)
    }

    @Test
    fun aFullQueueRefusesAndNeverDrops() {
        var queue = PendingQueue()
        for (i in 1..ReminderLimits.MAX_QUEUE) {
            val r = PendingQueues.append(queue, dose(i))
            queue = (r as AppendResult.Added).queue
        }
        assertEquals(ReminderLimits.MAX_QUEUE, queue.items.size)
        assertEquals(AppendResult.Full, PendingQueues.append(queue, dose(9999)))
        assertEquals(AppendResult.AlreadyQueued, PendingQueues.append(queue, dose(1)))
        assertEquals(AppendResult.Invalid, PendingQueues.append(PendingQueue(), dose(1).copy(zoneId = "x|y")))
        assertEquals(dose(1), queue.items.first())
        val text = QueueCodec.encode(queue)
        val roundTrip = ok(QueueCodec.decode(text))
        assertEquals(queue, roundTrip.value)
        val extra = ok(QueueCodec.decode(text + QueueCodec.encode(PendingQueue(listOf(dose(9999)))).lines()[1] + "\n"))
        assertEquals(1, extra.skipped)
        assertEquals(ReminderLimits.MAX_QUEUE, extra.value.items.size)
        assertEquals(ReminderLimits.MAX_QUEUE - 1, PendingQueues.remove(queue, setOf(dose(1).id)).items.size)
    }

    @Test
    fun codecInputTypesHaveNoFieldForNamesDosesOrNotes() {
        val forbidden = Regex("label|name|unit|dose(?!Out)|note|amount|strength|text|title", RegexOption.IGNORE_CASE)
        val types = listOf(
            ReminderRules::class, PersonRules::class, RefillInstant::class, ReminderLedger::class, Snooze::class, RefillKey::class,
            PendingDose::class, PendingQueue::class, com.pirlruc.medsilo.domain.medication.ScheduleRule::class, DoseSlot::class,
        )
        for (type in types) {
            val names = type.java.declaredFields.map { it.name }.filter { it != "Companion" }
            assertTrue(names.isNotEmpty(), type.simpleName)
            assertEquals(emptyList<String>(), names.filter { forbidden.containsMatchIn(it) }, type.simpleName)
        }
        val schedule = RulesCodec.encode(ReminderFixtures.rules()) + LedgerCodec.encode(ReminderFixtures.ledger())
        assertFalse(schedule.contains("Synthetic"))
    }

    @Test
    fun aliasIsRandomHexOfAtMost32Characters() {
        assertEquals("000102030405060708090a0b0c0d0e0f", Alias.fromRandom(ByteArray(16) { it.toByte() }))
        assertEquals("ff".repeat(16), Alias.fromRandom(ByteArray(16) { -1 }))
        assertNull(Alias.fromRandom(ByteArray(15)))
        assertTrue(Alias.isValid("a"))
        assertTrue(Alias.isValid("f".repeat(32)))
        assertFalse(Alias.isValid("f".repeat(33)))
        assertFalse(Alias.isValid(""))
        assertFalse(Alias.isValid("ABC"))
        assertFalse(Alias.isValid("ghi"))
    }
}
