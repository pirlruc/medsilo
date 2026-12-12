package com.pirlruc.medsilo.domain.reminder

import com.pirlruc.medsilo.domain.medication.DoseOutcome
import com.pirlruc.medsilo.domain.medication.MedicationValidator

/** The result of [PendingQueues.append]. */
sealed interface AppendResult {
    /** The outcome was added; [queue] is the new queue. */
    data class Added(val queue: PendingQueue) : AppendResult

    /** An outcome with the same id is already queued; nothing changed. */
    data object AlreadyQueued : AppendResult

    /** The queue holds [ReminderLimits.MAX_QUEUE] outcomes; the append is refused and nothing is dropped. */
    data object Full : AppendResult

    /** The outcome has a field a reader would reject. */
    data object Invalid : AppendResult
}

/** Operations on the pending queue. */
object PendingQueues {
    /** [dose] added at the end of [queue], or the reason it was not. A full queue never drops an older entry. */
    fun append(queue: PendingQueue, dose: PendingDose): AppendResult = when {
        !QueueCodec.valid(dose) -> AppendResult.Invalid
        queue.items.any { it.id == dose.id } -> AppendResult.AlreadyQueued
        queue.items.size >= ReminderLimits.MAX_QUEUE -> AppendResult.Full
        else -> AppendResult.Added(PendingQueue(queue.items + dose))
    }

    /** [queue] without the outcomes whose ids are in [drained]. */
    fun remove(queue: PendingQueue, drained: Set<String>): PendingQueue = PendingQueue(queue.items.filter { it.id !in drained })
}

/**
 * Text codec for `rem.queue.v1`: outcomes tapped on a notification while the app was locked, oldest first, capped at
 * [ReminderLimits.MAX_QUEUE].
 *
 * ```
 * rem.queue.v1
 * Q|<id>|<alias>|<medicationId>|<scheduleId>|<epochDay>|<minute>|<T or S>|<loggedAtMs>|<zoneId>|<schedUtcMs>
 * ```
 * [decode] never throws; a bad or surplus line is skipped and counted. [encode] writes only values [decode] accepts.
 */
object QueueCodec {
    /** The header line, which carries the format version. */
    const val HEADER: String = "rem.queue.v1"

    private const val FIELDS = 11
    private const val IDX_ALIAS = 2
    private const val IDX_MED = 3
    private const val IDX_SCHED = 4
    private const val IDX_DAY = 5
    private const val IDX_MINUTE = 6
    private const val IDX_OUTCOME = 7
    private const val IDX_LOGGED = 8
    private const val IDX_ZONE = 9
    private const val IDX_UTC = 10

    /** True when every field of [d] is one [decode] accepts. */
    fun valid(d: PendingDose): Boolean = MedicationValidator.isUuid(d.id) &&
        Alias.isValid(d.personId) &&
        MedicationValidator.isUuid(d.medicationId) &&
        Wire.slotValid(d.slot()) &&
        d.loggedAtMs in 0L..ReminderLimits.MAX_MS &&
        d.schedUtcMs in 0L..ReminderLimits.MAX_MS &&
        MedicationValidator.zoneValid(d.zoneId)

    /** The text for [queue]; entries [decode] would reject, and duplicate ids, are left out, and at most 256 are written. */
    fun encode(queue: PendingQueue): String {
        val out = StringBuilder(HEADER).append('\n')
        queue.items.filter(::valid).distinctBy { it.id }.take(ReminderLimits.MAX_QUEUE).forEach {
            out.append(
                Wire.join(
                    "Q", it.id, it.personId, it.medicationId, it.scheduleId, it.epochDay, it.minute,
                    if (it.outcome ==
                        DoseOutcome.TAKEN
                    ) {
                        "T"
                    } else {
                        "S"
                    },
                    it.loggedAtMs, it.zoneId, it.schedUtcMs,
                ),
            ).append('\n')
        }
        return out.toString()
    }

    /** Reads [text]; null or blank text is an empty queue. */
    fun decode(text: String?): CodecResult<PendingQueue> = when (val rows = Wire.rows(text, HEADER)) {
        Wire.Rows.Missing -> CodecResult.Ok(PendingQueue(), 0)
        Wire.Rows.Bad -> CodecResult.Unreadable
        is Wire.Rows.Found -> {
            val items = LinkedHashMap<String, PendingDose>()
            var skipped = 0
            for (row in rows.rows) {
                val dose = parse(row)
                if (dose != null && dose.id !in items && items.size < ReminderLimits.MAX_QUEUE) items[dose.id] = dose else skipped++
            }
            CodecResult.Ok(PendingQueue(items.values.toList()), skipped)
        }
    }

    private fun parse(row: List<String>): PendingDose? {
        if (row.size != FIELDS || row[0] != "Q") return null
        val outcome = when (row[IDX_OUTCOME]) {
            "T" -> DoseOutcome.TAKEN
            "S" -> DoseOutcome.SKIPPED
            else -> return null
        }
        val day = Wire.day(row[IDX_DAY])
        val minute = Wire.minute(row[IDX_MINUTE])
        val logged = Wire.ms(row[IDX_LOGGED])
        val utc = Wire.ms(row[IDX_UTC])
        if (day == null || minute == null || logged == null || utc == null) return null
        val dose = PendingDose(row[1], row[IDX_ALIAS], row[IDX_MED], row[IDX_SCHED], day, minute, outcome, logged, row[IDX_ZONE], utc)
        return dose.takeIf(::valid)
    }
}
