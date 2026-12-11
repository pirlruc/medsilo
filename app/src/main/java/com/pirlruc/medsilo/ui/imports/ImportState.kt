package com.pirlruc.medsilo.ui.imports

import com.pirlruc.medsilo.data.BatchDeleteResult
import com.pirlruc.medsilo.data.ImportResult
import com.pirlruc.medsilo.data.health.HealthAvailability
import com.pirlruc.medsilo.domain.reading.GlucoseContext
import com.pirlruc.medsilo.domain.reading.GlucoseUnit
import com.pirlruc.medsilo.domain.reading.ReadingKind
import com.pirlruc.medsilo.domain.reading.ReadingSource
import com.pirlruc.medsilo.domain.reading.csv.CsvHints
import com.pirlruc.medsilo.domain.reading.csv.CsvNeed
import com.pirlruc.medsilo.domain.reading.csv.DateOrder
import java.time.Instant

/** Where an import reads from. One screen and one save path serve both (D7). */
enum class ImportOrigin { FILE, HEALTH_CONNECT }

/** How far back a Health Connect read goes. [SINCE_LAST] starts a day before the newest reading already imported from it. */
enum class HealthWindow(val days: Long?) {
    DAYS_7(7),
    DAYS_30(30),
    DAYS_90(90),
    SINCE_LAST(null),
}

/**
 * The Health Connect panel: availability (null while it is checked), the kinds allowed now, the window, and how often
 * each kind's request came back declined. Permission state only; no health value is here.
 */
data class HealthPanel(
    val availability: HealthAvailability? = null,
    val granted: Set<ReadingKind> = emptySet(),
    val window: HealthWindow = HealthWindow.DAYS_30,
    val declined: Map<ReadingKind, Int> = emptyMap(),
    /** A read found this kind's permission gone. */
    val missing: ReadingKind? = null,
    /** "How this works" is open. */
    val showHow: Boolean = false,
)

/** Why rows were left out of an import, as fixed reasons. Never file text. */
enum class ImportSkip {
    NO_VALUE,
    OUT_OF_METER_RANGE,
    BAD_NUMBER,
    AMBIGUOUS_NUMBER,
    BAD_DATE,
    IMPLAUSIBLE,
    RECORD_TYPE_IGNORED,
    SHORT_ROW,
    BAD_UNIT,
    FUTURE_TIME,
    CHECK_FAILED,
    NOT_USABLE,
}

/** How many rows were left out for [reason]. */
data class SkipCount(val reason: ImportSkip, val count: Int)

/** One of at most ten sample rows of the preview. */
data class SampleRow(
    val at: Instant,
    val offsetSec: Int,
    val value: String,
    val value2: String?,
    val unit: String,
    val context: GlucoseContext?,
)

/**
 * What the preview shows. Counts, a date range, the zone, the choices, and at most ten sample rows: the rows to save
 * are held by the view model, never here. [needs] not empty means nothing was read yet: the person chooses first.
 */
data class ImportSummary(
    val source: ReadingSource,
    val kind: ReadingKind,
    val count: Int,
    val from: Instant?,
    val to: Instant?,
    val skipped: Int,
    val reasons: List<SkipCount>,
    val needs: Set<CsvNeed>,
    val unit: GlucoseUnit?,
    val dateOrder: DateOrder?,
    val zone: String,
    val samples: List<SampleRow>,
    val truncated: Boolean,
)

/** Why an import stopped. Fixed codes only. */
enum class ImportFailure {
    UNREADABLE,
    TOO_LARGE,
    EMPTY,
    NOT_RECOGNISED,
    UNIT_CONFLICT,
    PERMISSION_MISSING,
    UNAVAILABLE,
    HEALTH_FAILED,
    LOCKED,
    SAVE_FAILED,
    REFUSED,
}

/** Where Undo stands on the done step. */
enum class UndoState { AVAILABLE, RUNNING, DONE, FAILED }

/** The steps of one import. [Closed] is terminal. */
sealed interface ImportStep {
    /** Choosing a file, or the Health Connect panel. */
    data object Idle : ImportStep

    /** [choices] are the answers a file is read again with; empty on the first read. */
    data class Reading(val kind: ReadingKind, val choices: CsvHints = CsvHints()) : ImportStep

    /** [choices] are the answers to [ImportSummary.needs] picked so far. */
    data class Preview(val summary: ImportSummary, val choices: CsvHints = CsvHints()) : ImportStep {
        /** Confirm is allowed only when nothing is left to choose and there is something to save. */
        val canConfirm: Boolean get() = summary.needs.isEmpty() && summary.count > 0
    }

    data class Saving(val summary: ImportSummary) : ImportStep

    /** [added] new rows; [skipped] already there or left out. [undone] rows were removed by Undo. */
    data class Done(
        val added: Int,
        val skipped: Int,
        val batchId: String?,
        val undo: UndoState = UndoState.AVAILABLE,
        val undone: Int = 0,
    ) : ImportStep

    data class Failed(val reason: ImportFailure) : ImportStep

    /** The vault closed: what was read was dropped. Terminal. */
    data object Closed : ImportStep
}

/** The import screen (CUI-ARCH-001). */
data class ImportUiState(val origin: ImportOrigin, val step: ImportStep = ImportStep.Idle, val health: HealthPanel = HealthPanel())

/** Anything the import reducer handles. */
sealed interface ImportAction

/** What the person did. */
sealed interface ImportEvent : ImportAction {
    /** The picker came back; [chosen] is false when nothing was picked. The file itself goes to the view model only. */
    data class Picked(val chosen: Boolean) : ImportEvent

    data class SetWindow(val window: HealthWindow) : ImportEvent

    /** The permission dialog for [kind] came back; [allowed] says whether that one permission is granted now. */
    data class PermissionAnswered(val kind: ReadingKind, val allowed: Boolean) : ImportEvent

    /** Read [kind] from Health Connect. */
    data class Start(val kind: ReadingKind) : ImportEvent

    data class ChooseUnit(val unit: GlucoseUnit) : ImportEvent

    data class ChooseOrder(val order: DateOrder) : ImportEvent

    data object Confirm : ImportEvent

    data object Undo : ImportEvent

    /** Back to the start: stops a read, drops a preview, or leaves a failure or a finished import. */
    data object Cancel : ImportEvent

    data class ShowHow(val show: Boolean) : ImportEvent
}

/** What came back from work the view model started. */
sealed interface ImportResultAction : ImportAction {
    data class Checked(val availability: HealthAvailability, val granted: Set<ReadingKind>) : ImportResultAction

    data class Prepared(val summary: ImportSummary) : ImportResultAction

    data class ReadFailed(val reason: ImportFailure) : ImportResultAction

    /** [result] null: the save threw or there was nothing held to save. */
    data class SaveDone(val result: ImportResult?) : ImportResultAction

    data class UndoDone(val result: BatchDeleteResult?) : ImportResultAction
}
