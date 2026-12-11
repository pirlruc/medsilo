package com.pirlruc.medsilo.ui.records.lab

import com.pirlruc.medsilo.data.EditedRow
import com.pirlruc.medsilo.data.LabReviewSave
import com.pirlruc.medsilo.data.LabSaveResult
import com.pirlruc.medsilo.data.RecordHeaderPatch
import com.pirlruc.medsilo.data.ocr.ScanFailure
import com.pirlruc.medsilo.domain.lab.Comparator
import com.pirlruc.medsilo.domain.lab.LabIssue
import com.pirlruc.medsilo.domain.lab.LabResult
import com.pirlruc.medsilo.domain.lab.LabResultDraft
import com.pirlruc.medsilo.domain.lab.LabResultValidator
import com.pirlruc.medsilo.domain.lab.parse.Confidence
import com.pirlruc.medsilo.domain.lab.parse.ParsedReport
import com.pirlruc.medsilo.domain.lab.parse.ParsedRow
import com.pirlruc.medsilo.domain.lab.parse.RowNote
import com.pirlruc.medsilo.domain.record.MedicalRecord
import com.pirlruc.medsilo.domain.record.RecordIssue

/**
 * One row under review. [key] is stable while the row lives, for list identity; test tags use the row's position.
 * [notes] and [candidates] come from the parser and are shown only here. [attachmentId] is the file an edited row was
 * read from (`EditAll`). [saveIssues] are what the last save reported for this row; editing the row clears them.
 */
data class LabRowUi(
    val key: Int,
    val draft: LabResultDraft,
    val accepted: Boolean,
    val notes: Set<RowNote> = emptySet(),
    val candidates: List<String> = emptyList(),
    val attachmentId: String? = null,
    val saveIssues: Set<LabIssue> = emptySet(),
) {
    /** What the repository would refuse in this row, plus what the last save reported. */
    val issues: Set<LabIssue> get() = LabResultValidator.check(LabResultValidator.clean(draft)) + saveIssues
}

/** A header value read from the report that may be copied to the record. Off unless the person ticks it. */
data class HeaderOffer<T>(val value: T, val use: Boolean)

/** A fixed message shown above the rows after a save did not go through. Nothing in it comes from the report. */
enum class LabMessage { NO_RECORD, ATTACHMENT_GONE, LOCKED, SAVE_FAILED }

/** Which chooser is open over the form, for the row at [index]. */
sealed interface LabPicker {
    val index: Int

    /** Choosing a catalogue test; [query] filters the list. */
    data class Analyte(override val index: Int, val query: String = "") : LabPicker

    /** The catalogue units of the row's test. */
    data class Units(override val index: Int) : LabPicker

    data class Comparators(override val index: Int) : LabPicker
}

/**
 * Everything the review form holds. [attachmentId] null is "Edit values" (every row of the record is replaced);
 * otherwise the rows were read from that file. The recognised report text is not here: the view model keeps it.
 */
data class LabReviewForm(
    val recordId: String,
    val attachmentId: String?,
    val rows: List<LabRowUi>,
    val indexText: Boolean = true,
    /** True when a file had more pages than were read. */
    val truncated: Boolean = false,
    val date: HeaderOffer<Long>? = null,
    val lab: HeaderOffer<String>? = null,
    val batchIssues: Set<LabIssue> = emptySet(),
    val recordIssues: Set<RecordIssue> = emptySet(),
    val message: LabMessage? = null,
    val picker: LabPicker? = null,
    val confirmDiscard: Boolean = false,
    /** Something was changed, so leaving asks first. */
    val edited: Boolean = false,
    val nextKey: Int = rows.size,
) {
    /** Confirm saves the accepted rows; it is refused while any of them has an issue. */
    val canConfirm: Boolean get() = rows.none { it.accepted && it.issues.isNotEmpty() }
}

/** The review screen (CUI-ARCH-001). [Closed] is terminal: once the vault closes nothing else is accepted. */
sealed interface LabReviewUiState {
    /** "Edit values" is reading the stored rows. */
    data object Loading : LabReviewUiState

    /** Reading page [page] of [pages] on this device; both are 0 before the first page. */
    data class Processing(val page: Int = 0, val pages: Int = 0) : LabReviewUiState

    /** The file held no text. */
    data object NoText : LabReviewUiState

    data class Failed(val reason: ScanFailure) : LabReviewUiState

    /** The record or the file is gone. */
    data object Gone : LabReviewUiState

    data class Review(val form: LabReviewForm) : LabReviewUiState

    /** The save is running; input is blocked. */
    data class Saving(val form: LabReviewForm) : LabReviewUiState

    /** Saved; the screen goes back to the record. */
    data object Saved : LabReviewUiState

    /** Left without saving; the screen goes back to the record. */
    data object Left : LabReviewUiState

    /** The vault closed (lock, eviction, person switch): rows and text were dropped. Terminal. */
    data object Closed : LabReviewUiState
}

/** Anything the reducer handles: what the person did, or what came back from work the view model started. */
sealed interface LabReviewAction

/** What the person did on the review screen. Indexes are row positions. */
sealed interface LabReviewEvent : LabReviewAction {
    data class ToggleAccept(override val index: Int) : LabRowEvent

    data class SetName(override val index: Int, val text: String) : LabRowEvent

    data class SetValue(override val index: Int, val text: String) : LabRowEvent

    data class SetUnit(override val index: Int, val text: String) : LabRowEvent

    data class SetLow(override val index: Int, val text: String) : LabRowEvent

    data class SetHigh(override val index: Int, val text: String) : LabRowEvent

    data class SetComparator(override val index: Int, val comparator: Comparator) : LabRowEvent

    /** [analyteId] null keeps the printed name with no catalogue test. [name] fills a blank name. */
    data class PickAnalyte(override val index: Int, val analyteId: String?, val name: String) : LabRowEvent

    data class Remove(val index: Int) : LabReviewEvent

    data class OpenPicker(val picker: LabPicker) : LabReviewEvent

    data class SetPickerQuery(val query: String) : LabReviewEvent

    data object ClosePicker : LabReviewEvent

    data object AddRow : LabReviewEvent

    data class SetIndexText(val on: Boolean) : LabReviewEvent

    data class SetUseDate(val on: Boolean) : LabReviewEvent

    data class SetUseLab(val on: Boolean) : LabReviewEvent

    data object DismissMessage : LabReviewEvent

    data object Confirm : LabReviewEvent

    /** Cancel or system back: leaves at once, or asks first when something was changed. */
    data object Cancel : LabReviewEvent

    data object Discard : LabReviewEvent

    data object KeepEditing : LabReviewEvent

    /** Read the file again after a failure. */
    data object Retry : LabReviewEvent

    /** After "no text": an empty form to type values into. */
    data object AddByHand : LabReviewEvent
}

/** A change to the row at [index]. */
sealed interface LabRowEvent : LabReviewEvent {
    val index: Int
}

/** What came back from the scan, the stored rows, or the save. */
sealed interface LabReviewResult : LabReviewAction {
    data class Progress(val page: Int, val pages: Int) : LabReviewResult

    /** The scan read rows; [record] decides which header offers start ticked. */
    data class Read(val report: ParsedReport, val record: MedicalRecord) : LabReviewResult

    data object NoText : LabReviewResult

    data class ScanFailed(val reason: ScanFailure) : LabReviewResult

    data object Gone : LabReviewResult

    /** The stored rows for "Edit values". */
    data class Seeded(val rows: List<LabResult>) : LabReviewResult

    /** [result] null: the save threw (the database closed under it). */
    data class SaveDone(val result: LabSaveResult?) : LabReviewResult
}

/** The one reducer of the review screen. Pure; property-tested. */
object LabReviewReducer {
    /** The initial state: scanning a file, or reading the stored rows. */
    fun start(attachmentId: String?): LabReviewUiState =
        if (attachmentId == null) LabReviewUiState.Loading else LabReviewUiState.Processing()

    fun reduce(state: LabReviewUiState, action: LabReviewAction, recordId: String, attachmentId: String?): LabReviewUiState = when (state) {
        LabReviewUiState.Closed, LabReviewUiState.Saved, LabReviewUiState.Left -> state
        is LabReviewUiState.Review -> review(state.form, action)
        is LabReviewUiState.Saving -> saving(state, action)
        else -> waiting(state, action, recordId, attachmentId)
    }

    private fun waiting(state: LabReviewUiState, action: LabReviewAction, recordId: String, attachmentId: String?): LabReviewUiState =
        when (action) {
            is LabReviewResult -> arrived(state, action, recordId, attachmentId)
            LabReviewEvent.Retry -> if (state is LabReviewUiState.Failed) LabReviewUiState.Processing() else state
            LabReviewEvent.AddByHand -> if (state is LabReviewUiState.NoText) handForm(recordId, attachmentId) else state
            LabReviewEvent.Cancel -> LabReviewUiState.Left
            else -> state
        }

    private fun arrived(state: LabReviewUiState, result: LabReviewResult, recordId: String, attachmentId: String?): LabReviewUiState =
        when (result) {
            is LabReviewResult.Progress -> if (state is LabReviewUiState.Processing) {
                LabReviewUiState.Processing(
                    result.page,
                    result.pages,
                )
            } else {
                state
            }
            is LabReviewResult.Read -> LabReviewUiState.Review(LabRows.fromReport(recordId, attachmentId, result.report, result.record))
            LabReviewResult.NoText -> LabReviewUiState.NoText
            is LabReviewResult.ScanFailed -> LabReviewUiState.Failed(result.reason)
            LabReviewResult.Gone -> LabReviewUiState.Gone
            is LabReviewResult.Seeded -> LabReviewUiState.Review(LabRows.fromStored(recordId, result.rows))
            is LabReviewResult.SaveDone -> state
        }

    private fun handForm(recordId: String, attachmentId: String?): LabReviewUiState =
        LabReviewUiState.Review(LabReviewForm(recordId, attachmentId, listOf(LabRows.blank(0)), indexText = false, nextKey = 1))

    private fun saving(state: LabReviewUiState.Saving, action: LabReviewAction): LabReviewUiState {
        if (action !is LabReviewResult.SaveDone) return state
        val form = state.form
        return when (val result = action.result) {
            is LabSaveResult.Saved -> LabReviewUiState.Saved
            is LabSaveResult.Invalid -> LabReviewUiState.Review(LabRows.withSaveIssues(form, result))
            LabSaveResult.NoRecord -> LabReviewUiState.Review(form.copy(message = LabMessage.NO_RECORD))
            LabSaveResult.AttachmentGone -> LabReviewUiState.Review(form.copy(message = LabMessage.ATTACHMENT_GONE))
            LabSaveResult.Locked -> LabReviewUiState.Review(form.copy(message = LabMessage.LOCKED))
            null -> LabReviewUiState.Review(form.copy(message = LabMessage.SAVE_FAILED))
        }
    }

    private fun review(form: LabReviewForm, action: LabReviewAction): LabReviewUiState = when (action) {
        LabReviewEvent.Confirm -> if (form.canConfirm) {
            LabReviewUiState.Saving(
                form.copy(message = null, picker = null),
            )
        } else {
            LabReviewUiState.Review(form)
        }
        LabReviewEvent.Cancel -> if (form.edited) LabReviewUiState.Review(form.copy(confirmDiscard = true)) else LabReviewUiState.Left
        LabReviewEvent.Discard -> LabReviewUiState.Left
        is LabReviewEvent -> LabReviewUiState.Review(edit(form, action))
        else -> LabReviewUiState.Review(form)
    }

    private fun edit(form: LabReviewForm, event: LabReviewEvent): LabReviewForm = when (event) {
        is LabRowEvent -> LabRows.editRow(form, event)
        is LabReviewEvent.OpenPicker -> form.copy(picker = event.picker.takeIf { it.index in form.rows.indices })
        is LabReviewEvent.SetPickerQuery -> form.copy(
            picker = (form.picker as? LabPicker.Analyte)?.copy(query = event.query) ?: form.picker,
        )
        LabReviewEvent.ClosePicker -> form.copy(picker = null)
        else -> formChange(form, event)
    }

    private fun formChange(form: LabReviewForm, event: LabReviewEvent): LabReviewForm = when (event) {
        LabReviewEvent.KeepEditing -> form.copy(confirmDiscard = false)
        LabReviewEvent.DismissMessage -> form.copy(message = null)
        is LabReviewEvent.SetIndexText -> form.copy(indexText = event.on, edited = true)
        is LabReviewEvent.SetUseDate -> form.copy(date = form.date?.copy(use = event.on), edited = true)
        is LabReviewEvent.SetUseLab -> form.copy(lab = form.lab?.copy(use = event.on), edited = true)
        LabReviewEvent.AddRow -> form.copy(
            rows = form.rows + LabRows.blank(form.nextKey),
            nextKey = form.nextKey + 1,
            edited = true,
            batchIssues = emptySet(),
        )
        is LabReviewEvent.Remove -> removed(form, event.index)
        else -> form
    }

    private fun removed(form: LabReviewForm, index: Int): LabReviewForm {
        if (index !in form.rows.indices) return form
        return form.copy(rows = form.rows.filterIndexed { i, _ -> i != index }, picker = null, edited = true, batchIssues = emptySet())
    }
}

/** Builds and changes rows. Pure. */
object LabRows {
    /** An empty, accepted row typed by hand. */
    fun blank(key: Int): LabRowUi = LabRowUi(key, LabResultDraft(null, "", Comparator.NONE, "", "", null, null), accepted = true)

    /** Rows proposed from [report]. Rows of low confidence start unticked. Header offers start off when the record has a value. */
    fun fromReport(recordId: String, attachmentId: String?, report: ParsedReport, record: MedicalRecord): LabReviewForm {
        val rows = report.rows.mapIndexed { index, row -> proposed(index, row) }
        val day = report.reportDate?.toEpochDay()?.takeIf { it != record.dateEpochDay }
        val lab = report.labName?.takeIf { it.isNotBlank() && it != record.provider }
        return LabReviewForm(
            recordId = recordId,
            attachmentId = attachmentId,
            rows = rows,
            truncated = report.truncated,
            date = day?.let { HeaderOffer(it, use = false) },
            lab = lab?.let { HeaderOffer(it, use = record.provider.isNullOrBlank()) },
        )
    }

    /** The stored rows of a record for "Edit values"; all start ticked. */
    fun fromStored(recordId: String, rows: List<LabResult>): LabReviewForm = LabReviewForm(
        recordId = recordId,
        attachmentId = null,
        rows = rows.mapIndexed { index, row ->
            val draft = LabResultDraft(
                analyteId = row.analyteId,
                rawName = row.rawName,
                comparator = row.comparator,
                value = row.value.toPlainString(),
                unit = row.unit,
                referenceLow = row.reference?.low?.toPlainString(),
                referenceHigh = row.reference?.high?.toPlainString(),
                referenceLowOpen = row.reference?.lowOpen ?: false,
                referenceHighOpen = row.reference?.highOpen ?: false,
            )
            LabRowUi(index, draft, accepted = true, attachmentId = row.attachmentId)
        },
        indexText = false,
    )

    private fun proposed(key: Int, row: ParsedRow): LabRowUi {
        val draft = LabResultDraft(
            analyteId = row.analyteId,
            rawName = row.rawName,
            comparator = row.comparator,
            value = row.value?.toPlainString() ?: row.rawValue,
            unit = row.unit ?: row.unitPrinted,
            referenceLow = row.reference?.low?.toPlainString(),
            referenceHigh = row.reference?.high?.toPlainString(),
            referenceLowOpen = row.reference?.lowOpen ?: false,
            referenceHighOpen = row.reference?.highOpen ?: false,
        )
        return LabRowUi(key, draft, accepted = row.confidence != Confidence.LOW, notes = row.notes, candidates = row.candidates)
    }

    /** Applies a change to one row; an index that is gone changes nothing. */
    fun editRow(form: LabReviewForm, event: LabRowEvent): LabReviewForm {
        val row = form.rows.getOrNull(event.index) ?: return form
        // A picker is modal, so any row change is the choice it was opened for.
        return form.copy(rows = form.rows.toMutableList().also { it[event.index] = changed(row, event) }, picker = null, edited = true)
    }

    private fun changed(row: LabRowUi, event: LabRowEvent): LabRowUi = when (event) {
        is LabReviewEvent.ToggleAccept -> row.copy(accepted = !row.accepted)
        is LabReviewEvent.SetName -> row.withDraft(row.draft.copy(rawName = event.text))
        is LabReviewEvent.SetValue -> row.withDraft(row.draft.copy(value = event.text))
        is LabReviewEvent.SetUnit -> row.withDraft(row.draft.copy(unit = event.text))
        is LabReviewEvent.SetLow -> row.withDraft(row.draft.copy(referenceLow = event.text.ifBlank { null }))
        is LabReviewEvent.SetHigh -> row.withDraft(row.draft.copy(referenceHigh = event.text.ifBlank { null }))
        is LabReviewEvent.SetComparator -> row.withDraft(row.draft.copy(comparator = event.comparator))
        is LabReviewEvent.PickAnalyte -> row.withDraft(
            row.draft.copy(
                analyteId = event.analyteId,
                rawName = row.draft.rawName.ifBlank {
                    event.name
                },
            ),
        )
    }

    private fun LabRowUi.withDraft(next: LabResultDraft): LabRowUi = copy(draft = next, saveIssues = emptySet())

    /** Puts the issues of a refused save back on the rows they belong to. Request indexes count accepted rows only. */
    fun withSaveIssues(form: LabReviewForm, invalid: LabSaveResult.Invalid): LabReviewForm {
        val accepted = form.rows.indices.filter { form.rows[it].accepted }
        val byRow = invalid.rows.mapNotNull { (requestIndex, issues) -> accepted.getOrNull(requestIndex)?.let { it to issues } }.toMap()
        val rows = form.rows.mapIndexed { index, row -> row.copy(saveIssues = byRow[index].orEmpty()) }
        return form.copy(rows = rows, batchIssues = invalid.batch, recordIssues = invalid.record)
    }

    /** The save for [form]; [text] is the recognised report text, sent only when the toggle is on. */
    fun request(form: LabReviewForm, text: String?): LabReviewSave {
        val accepted = form.rows.filter { it.accepted }
        val attachmentId = form.attachmentId ?: return LabReviewSave.EditAll(
            form.recordId,
            accepted.map { EditedRow(LabResultValidator.clean(it.draft), it.attachmentId) },
        )
        return LabReviewSave.FromAttachment(
            recordId = form.recordId,
            attachmentId = attachmentId,
            rows = accepted.map { LabResultValidator.clean(it.draft) },
            extractedText = text.takeIf { form.indexText },
            header = RecordHeaderPatch(
                dateEpochDay = form.date?.takeIf { it.use }?.value,
                provider = form.lab?.takeIf { it.use }?.value,
            ),
        )
    }
}
