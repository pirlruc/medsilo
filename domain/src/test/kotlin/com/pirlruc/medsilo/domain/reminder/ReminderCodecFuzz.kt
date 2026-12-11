package com.pirlruc.medsilo.domain.reminder

/**
 * Jazzer entry for the three persisted reminder texts, which are untrusted until proven otherwise (APP-PARSE-001). The
 * same bytes go to every decoder. Decoding may not throw, may not exceed a cap, and whatever decodes must encode to
 * text that decodes to the same value with nothing skipped.
 */
class ReminderCodecFuzz {
    companion object {
        private const val BOUND_NANOS = 10_000_000_000L

        @JvmStatic
        fun fuzzerTestOneInput(data: ByteArray) {
            val text = data.toString(Charsets.UTF_8)
            val started = System.nanoTime()
            val rules = RulesCodec.decode(text)
            if (rules is CodecResult.Ok) rulesStable(rules.value)
            val ledger = LedgerCodec.decode(text)
            if (ledger is CodecResult.Ok) ledgerStable(ledger.value)
            val queue = QueueCodec.decode(text)
            if (queue is CodecResult.Ok) queueStable(queue.value)
            check(System.nanoTime() - started < BOUND_NANOS) { "decode took too long" }
        }

        private fun rulesStable(rules: ReminderRules) {
            check(rules.persons.size <= ReminderLimits.MAX_PERSONS) { "too many people" }
            check(rules.persons.all { Alias.isValid(it.alias) && it.schedules.size <= ReminderLimits.MAX_SCHEDULES }) { "person out of bounds" }
            val again = RulesCodec.decode(RulesCodec.encode(rules))
            check(again == CodecResult.Ok(rules, 0)) { "rules unstable" }
        }

        private fun ledgerStable(ledger: ReminderLedger) {
            check(ledger.fired.size <= ReminderLimits.MAX_FIRED && ledger.snoozes.size <= ReminderLimits.MAX_SNOOZES) { "ledger over cap" }
            check(ledger.snoozes.values.all { it.count in 0..LedgerCodec.MAX_SNOOZE_COUNT }) { "snooze count" }
            check(LedgerCodec.decode(LedgerCodec.encode(ledger)) == CodecResult.Ok(ledger, 0)) { "ledger unstable" }
        }

        private fun queueStable(queue: PendingQueue) {
            check(queue.items.size <= ReminderLimits.MAX_QUEUE) { "queue over cap" }
            check(queue.items.map { it.id }.toSet().size == queue.items.size) { "duplicate ids" }
            check(QueueCodec.decode(QueueCodec.encode(queue)) == CodecResult.Ok(queue, 0)) { "queue unstable" }
        }
    }
}
