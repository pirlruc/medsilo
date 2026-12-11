package com.pirlruc.medsilo.domain.reminder

import com.pirlruc.medsilo.domain.medication.DoseSlot
import com.pirlruc.medsilo.domain.medication.MedicationValidator

/**
 * Text codec for `rem.ledger.v1`: fired slot ids, snoozes, sent refill reminders, armed slots and the last evaluation
 * time. No label, dose or note can appear: the only fields are ids, local days, minutes and instants.
 *
 * ```
 * rem.ledger.v1
 * T|<lastEvaluatedMs>
 * F|<scheduleId>|<epochDay>|<minute>
 * Z|<scheduleId>|<epochDay>|<minute>|<untilMs or ->|<count 0..3>
 * X|<alias>|<medicationId>|<instantMs>
 * A|<scheduleId>|<epochDay>|<minute>
 * ```
 * [decode] never throws; a bad line is skipped and counted. [encode] writes only values [decode] accepts.
 */
object LedgerCodec {
    /** The header line, which carries the format version. */
    const val HEADER: String = "rem.ledger.v1"

    /** Most snoozes one slot may use. */
    const val MAX_SNOOZE_COUNT: Int = 3

    private const val NONE = "-"
    private const val SLOT_FIELDS = 4
    private const val SNOOZE_FIELDS = 6
    private const val REFILL_FIELDS = 4
    private const val IDX_MINUTE = 3
    private const val IDX_UNTIL = 4
    private const val IDX_COUNT = 5
    private val SLOT_ORDER = compareBy<DoseSlot>({ it.scheduleId }, { it.epochDay }, { it.minute })

    /** The text for [ledger]. Values that [decode] would reject, and entries over the caps, are left out. */
    fun encode(ledger: ReminderLedger): String {
        val out = StringBuilder(HEADER).append('\n')
        out.append(Wire.join("T", ledger.lastEvaluatedMs.coerceIn(0L, ReminderLimits.MAX_MS))).append('\n')
        ledger.fired.filter(Wire::slotValid).sortedWith(SLOT_ORDER).take(ReminderLimits.MAX_FIRED).forEach {
            out.append(slotLine("F", it)).append('\n')
        }
        snoozeEntries(ledger).forEach { (slot, snooze) ->
            out.append(Wire.join("Z", slot.scheduleId, slot.epochDay, slot.minute, snooze.untilMs ?: NONE, snooze.count)).append('\n')
        }
        ledger.refillSent.filter(::keyOk).sortedWith(compareBy({ it.alias }, { it.medicationId }, { it.instantMs }))
            .takeLast(ReminderLimits.MAX_REFILL_SENT)
            .forEach { out.append(Wire.join("X", it.alias, it.medicationId, it.instantMs)).append('\n') }
        ledger.armed.filter(Wire::slotValid).sortedWith(SLOT_ORDER).take(ReminderLimits.MAX_ARMED).forEach {
            out.append(slotLine("A", it)).append('\n')
        }
        return out.toString()
    }

    /** Reads [text]; null or blank text is an empty ledger. */
    fun decode(text: String?): CodecResult<ReminderLedger> = when (val rows = Wire.rows(text, HEADER)) {
        Wire.Rows.Missing -> CodecResult.Ok(ReminderLedger(), 0)
        Wire.Rows.Bad -> CodecResult.Unreadable
        is Wire.Rows.Found -> build(rows.rows)
    }

    private fun build(rows: List<List<String>>): CodecResult<ReminderLedger> {
        val b = Builder()
        var skipped = 0
        for (row in rows) if (!b.accept(row)) skipped++
        return CodecResult.Ok(ReminderLedger(b.fired, b.snoozes, b.refillSent, b.armed, b.lastEvaluatedMs), skipped)
    }

    private fun snoozeEntries(ledger: ReminderLedger): List<Pair<DoseSlot, Snooze>> =
        ledger.snoozes.filter { (slot, s) -> Wire.slotValid(slot) && snoozeOk(s) }.toList().sortedWith(compareBy(SLOT_ORDER) { it.first })
            .take(ReminderLimits.MAX_SNOOZES)

    private fun snoozeOk(s: Snooze): Boolean =
        s.count in 0..MAX_SNOOZE_COUNT && (s.untilMs == null || s.untilMs in 0L..ReminderLimits.MAX_MS)

    private fun keyOk(k: RefillKey): Boolean =
        Alias.isValid(k.alias) && MedicationValidator.isUuid(k.medicationId) && k.instantMs in 0L..ReminderLimits.MAX_MS

    private fun slotLine(tag: String, slot: DoseSlot): String = Wire.join(tag, slot.scheduleId, slot.epochDay, slot.minute)

    private class Builder {
        val fired = LinkedHashSet<DoseSlot>()
        val snoozes = LinkedHashMap<DoseSlot, Snooze>()
        val refillSent = LinkedHashSet<RefillKey>()
        val armed = LinkedHashSet<DoseSlot>()
        var lastEvaluatedMs = 0L

        fun accept(row: List<String>): Boolean = when (row[0]) {
            "T" -> time(row)
            "F" -> slot(row, SLOT_FIELDS)?.takeIf { fired.size < ReminderLimits.MAX_FIRED }?.let { fired.add(it) } == true
            "A" -> slot(row, SLOT_FIELDS)?.takeIf { armed.size < ReminderLimits.MAX_ARMED }?.let { armed.add(it) } == true
            else -> pending(row)
        }

        private fun pending(row: List<String>): Boolean = when (row[0]) {
            "Z" -> snooze(row)
            "X" -> refill(row)
            else -> false
        }

        private fun time(row: List<String>): Boolean {
            val at = row.getOrNull(1)?.let(Wire::ms)
            if (row.size == 2 && at != null) lastEvaluatedMs = at
            return row.size == 2 && at != null
        }

        private fun slot(row: List<String>, size: Int): DoseSlot? = if (row.size ==
            size
        ) {
            Wire.slot(row[1], row[2], row[IDX_MINUTE])
        } else {
            null
        }

        private fun snooze(row: List<String>): Boolean {
            val slot = slot(row.take(SLOT_FIELDS), SLOT_FIELDS)
            val until = if (row.getOrNull(IDX_UNTIL) == NONE) -1L else row.getOrNull(IDX_UNTIL)?.let(Wire::ms)
            val count = row.getOrNull(IDX_COUNT)?.let { Wire.int(it, 0..MAX_SNOOZE_COUNT) }
            val ok = row.size == SNOOZE_FIELDS &&
                slot != null &&
                until != null &&
                count != null &&
                snoozes.size < ReminderLimits.MAX_SNOOZES &&
                slot !in snoozes
            if (ok) snoozes[slot] = Snooze(until.takeIf { it >= 0 }, count)
            return ok
        }

        private fun refill(row: List<String>): Boolean {
            val at = row.getOrNull(IDX_MINUTE)?.let(Wire::ms)
            val key = if (row.size == REFILL_FIELDS && at != null) RefillKey(row[1], row[2], at) else null
            val ok = key != null && keyOk(key) && refillSent.size < ReminderLimits.MAX_REFILL_SENT
            if (ok) refillSent += key
            return ok
        }
    }
}
