package com.pirlruc.medsilo.data

import com.pirlruc.medsilo.domain.lab.LabIssue
import com.pirlruc.medsilo.domain.lab.LabResultDraft
import com.pirlruc.medsilo.domain.record.RecordIssue

/** A change to a record's header made together with a lab review. A null field is left alone. */
data class RecordHeaderPatch(val dateEpochDay: Long? = null, val provider: String? = null)

/** One row of [LabReviewSave.EditAll] and the file it was read from, or null for a manual row. */
data class EditedRow(val draft: LabResultDraft, val attachmentId: String?)

/** What [RecordRepository.saveLabReview] stores. [recordId] is the record the rows belong to. */
sealed interface LabReviewSave {
    val recordId: String

    /** OCR confirm: replaces the rows read from [attachmentId]; rows from other files and manual rows stay. */
    data class FromAttachment(
        override val recordId: String,
        val attachmentId: String,
        /** Accepted rows only, in display order. */
        val rows: List<LabResultDraft>,
        /** Toggle on = the report text, toggle off = null (clears the stored text). */
        val extractedText: String?,
        val header: RecordHeaderPatch = RecordHeaderPatch(),
    ) : LabReviewSave

    /** "Edit values": replaces every row of the record. */
    data class EditAll(override val recordId: String, val rows: List<EditedRow>) : LabReviewSave
}

/** Outcome of [RecordRepository.saveLabReview]. */
sealed interface LabSaveResult {
    data class Saved(val count: Int) : LabSaveResult

    /** Nothing was written. Row indexes are positions in the request. */
    data class Invalid(
        val rows: Map<Int, Set<LabIssue>> = emptyMap(),
        /** [LabIssue.TOO_MANY_ROWS] when existing plus new rows exceed the limit. */
        val batch: Set<LabIssue> = emptySet(),
        /** The header patch broke a record rule. */
        val record: Set<RecordIssue> = emptySet(),
    ) : LabSaveResult

    data object NoRecord : LabSaveResult

    /** The file was removed, or is not a file of this record. */
    data object AttachmentGone : LabSaveResult

    /** The vault closed (lock, eviction, person switch) before the save committed. */
    data object Locked : LabSaveResult
}
