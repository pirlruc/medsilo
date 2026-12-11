package com.pirlruc.medsilo.data

import com.pirlruc.medsilo.domain.reading.GlucoseRange
import com.pirlruc.medsilo.domain.reading.GlucoseUnit
import com.pirlruc.medsilo.domain.reading.Reading
import com.pirlruc.medsilo.domain.reading.ReadingDraft
import com.pirlruc.medsilo.domain.reading.ReadingIssue
import com.pirlruc.medsilo.domain.reading.ReadingKind
import com.pirlruc.medsilo.domain.reading.ReadingSource
import java.time.Instant

/** Most rows one window query returns; one more is read to know that the window was cut. */
const val MAX_WINDOW_ROWS: Int = 50_000

/** The readings of one window in time order. [truncated] is true when the window held more than [MAX_WINDOW_ROWS]. */
data class ReadingWindow(val readings: List<Reading>, val truncated: Boolean)

/**
 * How glucose is shown: [displayUnit], and the [range] it is drawn against, kept in the unit it was entered in. A
 * display setting, never a target set by the app.
 */
data class GlucoseSetting(val displayUnit: GlucoseUnit, val range: GlucoseRange) {
    companion object {
        /** mg/dL against 70 to 180 mg/dL. */
        val DEFAULT: GlucoseSetting = GlucoseSetting(GlucoseUnit.MG_DL, GlucoseRange.DEFAULT)
    }
}

/** One confirmed import, as far as its rows still exist: [rows] is what is left to undo. */
data class ImportBatch(
    val batchId: String,
    val source: ReadingSource,
    val kind: ReadingKind,
    val rows: Int,
    val importedAt: Instant,
    val from: Instant,
    val to: Instant,
)

/** What to import: the checked [drafts] of one [source]. Never [ReadingSource.MANUAL]. */
data class ReadingImport(val source: ReadingSource, val drafts: List<ReadingDraft>) {
    init {
        require(source != ReadingSource.MANUAL) { "A manual reading is saved one at a time." }
    }
}

/** Outcome of [ReadingRepository.saveImport]. Anything but [Saved] wrote nothing. */
sealed interface ImportResult {
    /** [inserted] rows are new, [duplicates] were already there (or repeated in the file). [batchId] is null when nothing was added. */
    data class Saved(val inserted: Int, val duplicates: Int, val batchId: String?) : ImportResult

    /** Rows (by index) or the batch broke a rule; nothing was written. */
    data class Invalid(val rows: Map<Int, Set<ReadingIssue>> = emptyMap(), val batch: Set<ReadingIssue> = emptySet()) : ImportResult

    /** The vault closed (lock, eviction, person switch) or the database was closed underneath. */
    data object Locked : ImportResult
}

/** Outcome of [ReadingRepository.saveManual]. */
sealed interface ReadingSaveResult {
    data class Saved(val id: String) : ReadingSaveResult

    data class Invalid(val issues: Set<ReadingIssue>) : ReadingSaveResult

    /** The edit named no manual reading of that kind (deleted meanwhile, or an imported one). */
    data object NotFound : ReadingSaveResult

    data object Locked : ReadingSaveResult
}

/** Outcome of [ReadingRepository.saveSetting]. */
sealed interface SettingSaveResult {
    data object Saved : SettingSaveResult

    /** The range is not `0 < low < high` within plausible glucose values. */
    data object Invalid : SettingSaveResult

    data object Locked : SettingSaveResult
}

/** Outcome of [ReadingRepository.delete]. */
sealed interface DeleteResult {
    data object Deleted : DeleteResult

    data object NotFound : DeleteResult

    data object Locked : DeleteResult
}

/** Outcome of [ReadingRepository.deleteBatch]. */
sealed interface BatchDeleteResult {
    data class Deleted(val count: Int) : BatchDeleteResult

    data object Locked : BatchDeleteResult
}
