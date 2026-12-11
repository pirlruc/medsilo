package com.pirlruc.medsilo.ui.records.lab

import com.pirlruc.medsilo.data.EditedRow
import com.pirlruc.medsilo.data.LabReviewSave
import com.pirlruc.medsilo.data.LabSaveResult
import com.pirlruc.medsilo.data.RecordHeaderPatch
import com.pirlruc.medsilo.data.ocr.ScanFailure
import com.pirlruc.medsilo.domain.lab.Comparator
import com.pirlruc.medsilo.domain.lab.LabIssue
import com.pirlruc.medsilo.domain.lab.LabResultDraft
import com.pirlruc.medsilo.domain.record.RecordIssue
import com.pirlruc.medsilo.ui.records.RecordSamples
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class LabReviewReducerTest {
    private val record = RecordSamples.record()

    private fun reduce(state: LabReviewUiState, action: LabReviewAction, attachment: String? = "a1") = LabReviewReducer.reduce(state, action, "r1", attachment)

    private fun review(report: com.pirlruc.medsilo.domain.lab.parse.ParsedReport = LabSamples.mixed, recordOf: com.pirlruc.medsilo.domain.record.MedicalRecord = record): LabReviewForm = (reduce(LabReviewUiState.Processing(), LabReviewResult.Read(report, recordOf)) as LabReviewUiState.Review).form

    private fun LabReviewForm.on(vararg events: LabReviewEvent): LabReviewForm = events.fold(this) { form, event -> (reduce(LabReviewUiState.Review(form), event) as LabReviewUiState.Review).form }

    @Test
    fun startsByScanningOrLoading() {
        assertEquals(LabReviewUiState.Processing(), LabReviewReducer.start("a1"))
        assertEquals(LabReviewUiState.Loading, LabReviewReducer.start(null))
    }

    @Test
    fun processingShowsPagesThenTheProposals() {
        val progressed = reduce(LabReviewUiState.Processing(), LabReviewResult.Progress(2, 3))
        assertEquals(LabReviewUiState.Processing(2, 3), progressed)
        assertEquals(LabReviewUiState.Loading, reduce(LabReviewUiState.Loading, LabReviewResult.Progress(1, 1)))
        val form = review()
        assertEquals(listOf(true, false, true), form.rows.map { it.accepted })
        assertEquals("92", form.rows[0].draft.value)
        assertEquals(listOf(0, 1, 2), form.rows.map { it.key })
        assertEquals(null, form.rows[2].draft.referenceLow)
        assertEquals("5", form.rows[2].draft.referenceHigh)
        assertTrue(form.rows[2].draft.referenceHighOpen)
        assertEquals("mg/dl", form.rows[2].draft.unit)
        assertTrue(form.indexText)
        assertFalse(form.edited)
        assertEquals("a1", form.attachmentId)
    }

    @Test
    fun headerOffersStartOffWhenTheRecordHasAValue() {
        val form = review()
        assertEquals(HeaderOffer(LocalDate.of(2026, 1, 15).toEpochDay(), use = false), form.date)
        assertEquals(HeaderOffer("Synthetic Lab", use = false), form.lab)
        val bare = review(recordOf = record.copy(provider = null))
        assertEquals(HeaderOffer("Synthetic Lab", use = true), bare.lab)
        val same = review(LabSamples.report(date = LocalDate.ofEpochDay(record.dateEpochDay), lab = "Example Clinic"))
        assertNull(same.date)
        assertNull(same.lab)
        val none = review(LabSamples.report(date = null, lab = " "))
        assertNull(none.date)
        assertNull(none.lab)
    }

    @Test
    fun anUnreadableValueKeepsItsTextAndIsInvalid() {
        val form = review(LabSamples.report(listOf(LabSamples.parsed(value = null, reference = null))))
        assertEquals("9?", form.rows[0].draft.value)
        assertEquals(setOf(LabIssue.VALUE_INVALID), form.rows[0].issues)
        assertFalse(form.canConfirm)
        assertTrue(form.on(LabReviewEvent.ToggleAccept(0)).canConfirm)
    }

    @Test
    fun noTextOffersHandEntryAndFailuresRetry() {
        assertEquals(LabReviewUiState.NoText, reduce(LabReviewUiState.Processing(), LabReviewResult.NoText))
        val byHand = reduce(LabReviewUiState.NoText, LabReviewEvent.AddByHand) as LabReviewUiState.Review
        assertEquals(1, byHand.form.rows.size)
        assertFalse(byHand.form.indexText)
        assertEquals(1, byHand.form.nextKey)
        assertEquals(LabReviewUiState.Processing(), reduce(LabReviewUiState.Processing(), LabReviewEvent.AddByHand))
        val failed = reduce(LabReviewUiState.Processing(), LabReviewResult.ScanFailed(ScanFailure.TIMEOUT))
        assertEquals(LabReviewUiState.Failed(ScanFailure.TIMEOUT), failed)
        assertEquals(LabReviewUiState.Processing(), reduce(failed, LabReviewEvent.Retry))
        assertEquals(LabReviewUiState.NoText, reduce(LabReviewUiState.NoText, LabReviewEvent.Retry))
        assertEquals(LabReviewUiState.Gone, reduce(LabReviewUiState.Loading, LabReviewResult.Gone))
        assertEquals(LabReviewUiState.Gone, reduce(LabReviewUiState.Gone, LabReviewEvent.Confirm))
        assertEquals(LabReviewUiState.Gone, reduce(LabReviewUiState.Gone, LabReviewResult.SaveDone(null)))
    }

    @Test
    fun cancelLeavesAtOnceUnlessSomethingChanged() {
        assertEquals(LabReviewUiState.Left, reduce(LabReviewUiState.Processing(1, 2), LabReviewEvent.Cancel))
        assertEquals(LabReviewUiState.Left, reduce(LabReviewUiState.Review(review()), LabReviewEvent.Cancel))
        val edited = review().on(LabReviewEvent.SetValue(0, "93"))
        val asking = reduce(LabReviewUiState.Review(edited), LabReviewEvent.Cancel) as LabReviewUiState.Review
        assertTrue(asking.form.confirmDiscard)
        assertFalse(asking.form.on(LabReviewEvent.KeepEditing).confirmDiscard)
        assertEquals(LabReviewUiState.Left, reduce(asking, LabReviewEvent.Discard))
    }

    @Test
    fun terminalStatesIgnoreEverything() {
        listOf(LabReviewUiState.Closed, LabReviewUiState.Saved, LabReviewUiState.Left).forEach { terminal ->
            listOf(LabReviewEvent.Cancel, LabReviewEvent.Retry, LabReviewResult.Read(LabSamples.mixed, record), LabReviewResult.SaveDone(LabSaveResult.Saved(1)))
                .forEach { assertSame(terminal, reduce(terminal, it)) }
        }
    }

    @Test
    fun confirmMovesToSavingOnlyWhenEveryAcceptedRowIsValid() {
        val form = review().on(LabReviewEvent.OpenPicker(LabPicker.Units(0)))
        val saving = reduce(LabReviewUiState.Review(form.copy(message = LabMessage.LOCKED)), LabReviewEvent.Confirm) as LabReviewUiState.Saving
        assertNull(saving.form.message)
        assertNull(saving.form.picker)
        assertSame(saving, reduce(saving, LabReviewEvent.Confirm))
        assertSame(saving, reduce(saving, LabReviewEvent.Cancel))
        val broken = form.on(LabReviewEvent.SetValue(0, "abc"))
        assertEquals(LabReviewUiState.Review(broken), reduce(LabReviewUiState.Review(broken), LabReviewEvent.Confirm))
        assertEquals(LabReviewUiState.Review(broken), reduce(LabReviewUiState.Review(broken), LabReviewResult.Gone))
    }

    @Test
    fun saveResultsMapBackOntoTheForm() {
        val form = review()
        val saving = LabReviewUiState.Saving(form)
        assertEquals(LabReviewUiState.Saved, reduce(saving, LabReviewResult.SaveDone(LabSaveResult.Saved(2))))
        val messages = mapOf(
            LabSaveResult.NoRecord to LabMessage.NO_RECORD,
            LabSaveResult.AttachmentGone to LabMessage.ATTACHMENT_GONE,
            LabSaveResult.Locked to LabMessage.LOCKED,
            null to LabMessage.SAVE_FAILED,
        )
        messages.forEach { (result, message) ->
            val back = reduce(saving, LabReviewResult.SaveDone(result)) as LabReviewUiState.Review
            assertEquals(message, back.form.message)
            assertNull(back.form.on(LabReviewEvent.DismissMessage).message)
        }
        // Request index 1 is the second accepted row: row 2, because row 1 is unticked.
        val invalid = LabSaveResult.Invalid(mapOf(1 to setOf(LabIssue.NAME_BLANK), 9 to setOf(LabIssue.VALUE_INVALID)), setOf(LabIssue.TOO_MANY_ROWS), setOf(RecordIssue.DATE_OUT_OF_RANGE))
        val back = (reduce(saving, LabReviewResult.SaveDone(invalid)) as LabReviewUiState.Review).form
        assertEquals(listOf(emptySet(), emptySet(), setOf(LabIssue.NAME_BLANK)), back.rows.map { it.saveIssues })
        assertEquals(setOf(LabIssue.TOO_MANY_ROWS), back.batchIssues)
        assertEquals(setOf(RecordIssue.DATE_OUT_OF_RANGE), back.recordIssues)
        assertFalse(back.canConfirm)
        val fixed = back.on(LabReviewEvent.SetName(2, "Synthetic marker"))
        assertEquals(emptySet<LabIssue>(), fixed.rows[2].saveIssues)
        assertTrue(back.on(LabReviewEvent.AddRow).batchIssues.isEmpty())
        assertTrue(back.on(LabReviewEvent.Remove(0)).batchIssues.isEmpty())
        assertSame(saving, reduce(saving, LabReviewResult.Progress(1, 1)))
    }

    @Test
    fun everyRowEditChangesOnlyItsRowAndClosesThePicker() {
        val form = review().on(LabReviewEvent.OpenPicker(LabPicker.Comparators(1)))
        assertEquals(LabPicker.Comparators(1), form.picker)
        val edited = form.on(
            LabReviewEvent.ToggleAccept(1),
            LabReviewEvent.SetName(1, "Hb"),
            LabReviewEvent.SetValue(1, "13,4"),
            LabReviewEvent.SetUnit(1, "g/L"),
            LabReviewEvent.SetLow(1, "120"),
            LabReviewEvent.SetHigh(1, "160"),
            LabReviewEvent.SetComparator(1, Comparator.LE),
        )
        val row = edited.rows[1]
        assertTrue(row.accepted)
        assertEquals(LabResultDraft("hemoglobin", "Hb", Comparator.LE, "13,4", "g/L", "120", "160"), row.draft)
        assertEquals(form.rows[0], edited.rows[0])
        assertNull(edited.picker)
        assertTrue(edited.edited)
        val cleared = edited.on(LabReviewEvent.SetLow(1, " "), LabReviewEvent.SetHigh(1, ""))
        assertNull(cleared.rows[1].draft.referenceLow)
        assertNull(cleared.rows[1].draft.referenceHigh)
        assertEquals(form, form.copy().on(LabReviewEvent.SetValue(7, "1")))
        assertEquals(form, form.on(LabReviewEvent.Remove(7)))
    }

    @Test
    fun pickersOpenOnRealRowsAndTheAnalyteChoiceFillsABlankName() {
        val form = review()
        assertNull(form.on(LabReviewEvent.OpenPicker(LabPicker.Analyte(5))).picker)
        val open = form.on(LabReviewEvent.OpenPicker(LabPicker.Analyte(2)), LabReviewEvent.SetPickerQuery("pot"))
        assertEquals(LabPicker.Analyte(2, "pot"), open.picker)
        assertNull(open.on(LabReviewEvent.ClosePicker).picker)
        val units = form.on(LabReviewEvent.OpenPicker(LabPicker.Units(0)), LabReviewEvent.SetPickerQuery("x"))
        assertEquals(LabPicker.Units(0), units.picker)
        assertNull(form.on(LabReviewEvent.SetPickerQuery("x")).picker)
        val picked = open.on(LabReviewEvent.PickAnalyte(2, "potassium", "Potassium"))
        assertEquals("potassium", picked.rows[2].draft.analyteId)
        assertEquals("Synthetic marker", picked.rows[2].draft.rawName)
        val blank = form.on(LabReviewEvent.AddRow, LabReviewEvent.PickAnalyte(3, "potassium", "Potassium"))
        assertEquals("Potassium", blank.rows[3].draft.rawName)
        assertEquals(3, blank.rows[3].key)
        assertEquals(4, blank.nextKey)
        val none = picked.on(LabReviewEvent.PickAnalyte(2, null, ""))
        assertNull(none.rows[2].draft.analyteId)
    }

    @Test
    fun removeAndAddKeepKeysUnique() {
        val form = review().on(LabReviewEvent.Remove(0), LabReviewEvent.AddRow)
        assertEquals(listOf(1, 2, 3), form.rows.map { it.key })
        assertTrue(form.edited)
    }

    @Test
    fun togglesChangeTheHeaderAndTheIndexChoice() {
        val form = review().on(LabReviewEvent.SetUseDate(true), LabReviewEvent.SetUseLab(true), LabReviewEvent.SetIndexText(false))
        assertTrue(form.date!!.use)
        assertTrue(form.lab!!.use)
        assertFalse(form.indexText)
        val none = review(LabSamples.report(date = null, lab = null)).on(LabReviewEvent.SetUseDate(true), LabReviewEvent.SetUseLab(true))
        assertNull(none.date)
        assertNull(none.lab)
    }

    @Test
    fun theRequestHoldsAcceptedRowsCleanedAndTheTextOnlyWhenAsked() {
        val form = review().on(LabReviewEvent.SetValue(0, " 92,5 "), LabReviewEvent.SetUseLab(true))
        val request = LabRows.request(form, "SYNTHETIC REPORT") as LabReviewSave.FromAttachment
        assertEquals("a1", request.attachmentId)
        assertEquals(listOf("92.5", "4.2"), request.rows.map { it.value })
        assertEquals("SYNTHETIC REPORT", request.extractedText)
        assertEquals(RecordHeaderPatch(null, "Synthetic Lab"), request.header)
        val off = LabRows.request(form.on(LabReviewEvent.SetIndexText(false), LabReviewEvent.SetUseDate(true)), "SYNTHETIC REPORT") as LabReviewSave.FromAttachment
        assertNull(off.extractedText)
        assertEquals(LocalDate.of(2026, 1, 15).toEpochDay(), off.header.dateEpochDay)
    }

    @Test
    fun editValuesSeedsStoredRowsAndReplacesThemAll() {
        val stored = listOf(LabSamples.stored(0), LabSamples.stored(1, "potassium", "K", "4.2", "mmol/L", null, Comparator.LT, attachmentId = null))
        val seeded = reduce(LabReviewUiState.Loading, LabReviewResult.Seeded(stored), attachment = null) as LabReviewUiState.Review
        val form = seeded.form
        assertNull(form.attachmentId)
        assertFalse(form.indexText)
        assertEquals(LabResultDraft("potassium", "K", Comparator.LT, "4.2", "mmol/L", null, null), form.rows[1].draft)
        assertEquals("70", form.rows[0].draft.referenceLow)
        val request = LabRows.request(form.on(LabReviewEvent.ToggleAccept(0)), "ignored")
        assertEquals(LabReviewSave.EditAll("r1", listOf(EditedRow(form.rows[1].draft, null))), request)
    }
}
