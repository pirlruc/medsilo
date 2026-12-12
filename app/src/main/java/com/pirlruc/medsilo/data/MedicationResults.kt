package com.pirlruc.medsilo.data

import com.pirlruc.medsilo.domain.medication.DoseLog
import com.pirlruc.medsilo.domain.medication.DoseOutcome
import com.pirlruc.medsilo.domain.medication.DoseSlot
import com.pirlruc.medsilo.domain.medication.MedicationIssue
import com.pirlruc.medsilo.domain.medication.MergeDecision
import java.math.BigDecimal

/** Outcome of a medication, schedule or stock write. */
sealed interface MedicationSaveResult {
    data object Saved : MedicationSaveResult

    data class Invalid(val issues: Set<MedicationIssue>) : MedicationSaveResult

    /** The medication or schedule the write refers to does not exist. */
    data object NotFound : MedicationSaveResult

    /** The vault closed (lock, eviction, person switch) or the database was closed underneath. */
    data object Locked : MedicationSaveResult
}

/** Outcome of [MedicationRepository.logDose]. */
sealed interface DoseLogResult {
    /** [decision] is what the last-writer-wins merge did with the new row. */
    data class Logged(val decision: MergeDecision) : DoseLogResult

    /** The slot is not a slot of an existing schedule. */
    data object NotFound : DoseLogResult

    data object Locked : DoseLogResult
}

/** One planned dose with what the person recorded for it. [outcome] is null while nothing is recorded. */
data class SlotEntry(
    val slot: DoseSlot,
    val medicationId: String,
    val label: String,
    val unitsText: String,
    val doseUnits: BigDecimal,
    val instantMs: Long,
    val outcome: DoseOutcome?,
)

/** Outcome of [MedicationRepository.drainPending]. [applied] and [dropped] are queue entry ids; the caller removes both. */
sealed interface DrainResult {
    /** [applied] were merged into the log; [dropped] named a medication, schedule or slot that does not exist. */
    data class Drained(val applied: Set<String>, val dropped: Set<String>) : DrainResult {
        /** Every id the caller removes from the queue. */
        val settled: Set<String> get() = applied + dropped
    }

    /** Nothing was written; the queue stays as it is. */
    data object Locked : DrainResult
}

/** One recorded outcome for the history screen. [fromReminder] is true when it came from a notification action. */
data class DoseHistoryEntry(val log: DoseLog, val fromReminder: Boolean)
