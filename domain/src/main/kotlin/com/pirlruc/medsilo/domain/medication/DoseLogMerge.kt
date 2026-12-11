package com.pirlruc.medsilo.domain.medication

/** The ordering key of a dose log row: when it was logged, then its id. */
data class LogVersion(val loggedAtMs: Long, val id: String) : Comparable<LogVersion> {
    override fun compareTo(other: LogVersion): Int = compareValuesBy(this, other, { it.loggedAtMs }, { it.id })
}

/** What to do with an incoming dose log row for a slot that may already have one. */
enum class MergeDecision {
    /** No row exists for the slot: add it. */
    INSERT,

    /** The incoming row is newer: replace the existing one. */
    REPLACE,

    /** The existing row is newer or the same: keep it. */
    IGNORE,
}

/**
 * Last-writer-wins for dose log rows of one slot, ordered by `(loggedAtMs, id)`. The order is total, so replaying any
 * set of writes in any order, any number of times, ends with the same single row per slot.
 */
object DoseLogMerge {
    /** What to do with [incoming] when [existing] is the row already stored for the same slot (null when none). */
    fun decide(existing: LogVersion?, incoming: LogVersion): MergeDecision = when {
        existing == null -> MergeDecision.INSERT
        incoming > existing -> MergeDecision.REPLACE
        else -> MergeDecision.IGNORE
    }

    /** The version of [log]. */
    fun version(log: DoseLog): LogVersion = LogVersion(log.loggedAtMs, log.id)

    /** [rows] (one per slot) after applying [incoming] under [decide]. */
    fun apply(rows: Map<DoseSlot, DoseLog>, incoming: DoseLog): Map<DoseSlot, DoseLog> =
        when (decide(rows[incoming.slot]?.let(::version), version(incoming))) {
            MergeDecision.IGNORE -> rows
            MergeDecision.INSERT, MergeDecision.REPLACE -> rows + (incoming.slot to incoming)
        }
}
