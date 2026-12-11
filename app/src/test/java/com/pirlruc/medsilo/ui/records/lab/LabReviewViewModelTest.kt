package com.pirlruc.medsilo.ui.records.lab

import androidx.lifecycle.ViewModelStore
import com.pirlruc.medsilo.data.LabReviewSave
import com.pirlruc.medsilo.data.LabSaveResult
import com.pirlruc.medsilo.data.ocr.ScanFailure
import com.pirlruc.medsilo.data.ocr.ScanResult
import com.pirlruc.medsilo.domain.lab.LabIssue
import com.pirlruc.medsilo.domain.lab.LabResultValidator
import com.pirlruc.medsilo.domain.record.AttachmentInfo
import com.pirlruc.medsilo.domain.record.MediaType
import com.pirlruc.medsilo.ui.records.FakeRecordsData
import com.pirlruc.medsilo.ui.records.RecordSamples
import com.pirlruc.medsilo.ui.records.createdIn
import io.kotest.property.Arb
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.constant
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** A scan the test finishes by hand. [shielded] makes it ignore cancellation, like an ML Kit task that outlives a lock. */
private class ControlledScan(private val shielded: Boolean = false) {
    val calls = mutableListOf<AttachmentInfo>()
    var result = CompletableDeferred<ScanResult>()
    var cancelled = 0
    private var onPage: ((Int, Int) -> Unit)? = null

    val scan: LabScan = { info, page ->
        calls += info
        onPage = page
        try {
            if (shielded) withContext(NonCancellable) { result.await() } else result.await()
        } catch (cancel: CancellationException) {
            cancelled += 1
            throw cancel
        }
    }

    fun page(page: Int, pages: Int) = onPage!!(page, pages)

    fun finish(value: ScanResult) {
        result.complete(value)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class LabReviewViewModelTest {
    private val data = FakeRecordsData()
    private val text = "SYNTHETIC LAB REPORT - NOT REAL DATA"

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        data.records.value = listOf(RecordSamples.record(attachments = listOf(RecordSamples.attachment("a1", type = MediaType.PNG))))
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun model(scan: ControlledScan, attachment: String? = "a1") = LabReviewViewModel("r1", attachment, data, scan.scan)

    private fun LabReviewViewModel.review(): LabReviewForm = (state.value as LabReviewUiState.Review).form

    private fun read(scan: ControlledScan = ControlledScan()): Pair<LabReviewViewModel, ControlledScan> {
        val model = model(scan)
        scan.finish(ScanResult.Read(LabSamples.mixed, text))
        return model to scan
    }

    @Test
    fun scansTheFileShowsProgressAndSavesTheAcceptedRowsWithTheText() {
        val scan = ControlledScan()
        val model = model(scan)
        assertEquals(LabReviewUiState.Processing(), model.state.value)
        assertEquals("a1", scan.calls.single().id)
        scan.page(1, 2)
        assertEquals(LabReviewUiState.Processing(1, 2), model.state.value)
        scan.finish(ScanResult.Read(LabSamples.mixed, text))
        assertEquals(3, model.review().rows.size)
        assertTrue(model.holdsText)
        model.onEvent(LabReviewEvent.Confirm)
        val saved = data.labSaves.single() as LabReviewSave.FromAttachment
        assertEquals(text, saved.extractedText)
        assertEquals(2, saved.rows.size)
        assertEquals(LabReviewUiState.Saved, model.state.value)
        assertFalse(model.holdsText)
    }

    @Test
    fun lockDuringProcessingWipesAndCallsNothing() {
        val scan = ControlledScan()
        val model = model(scan)
        data.closeVault()
        assertEquals(LabReviewUiState.Closed, model.state.value)
        assertEquals(1, scan.cancelled)
        assertFalse(model.holdsText)
        assertTrue(data.labSaves.isEmpty())
        assertEquals(0, data.watchers)
    }

    @Test
    fun lockDuringReviewWipesTheRowsAndTheText() {
        val (model, _) = read()
        assertTrue(model.holdsText)
        data.closeVault()
        assertEquals(LabReviewUiState.Closed, model.state.value)
        assertFalse(model.holdsText)
        model.onEvent(LabReviewEvent.Confirm)
        model.onEvent(LabReviewEvent.Cancel)
        assertEquals(LabReviewUiState.Closed, model.state.value)
        assertTrue(data.labSaves.isEmpty())
    }

    @Test
    fun aResultArrivingAfterTheWipeIsIgnored() {
        val scan = ControlledScan(shielded = true)
        val model = model(scan)
        data.closeVault()
        scan.page(1, 1)
        scan.finish(ScanResult.Read(LabSamples.mixed, text))
        assertEquals(LabReviewUiState.Closed, model.state.value)
        assertFalse(model.holdsText)
    }

    @Test
    fun aSaveFinishingAfterTheWipeIsIgnored() {
        val (model, _) = read()
        val gate = CompletableDeferred<Unit>()
        data.gate = gate
        model.onEvent(LabReviewEvent.Confirm)
        data.closeVault()
        gate.complete(Unit)
        assertEquals(LabReviewUiState.Closed, model.state.value)
        assertEquals(1, data.labSaves.size)
    }

    @Test
    fun aDoubleConfirmMakesOneRepositoryCall() {
        val (model, _) = read()
        val gate = CompletableDeferred<Unit>()
        data.gate = gate
        model.onEvent(LabReviewEvent.Confirm)
        model.onEvent(LabReviewEvent.Confirm)
        assertTrue(model.state.value is LabReviewUiState.Saving)
        gate.complete(Unit)
        model.onEvent(LabReviewEvent.Confirm)
        assertEquals(1, data.labSaves.size)
        assertEquals(LabReviewUiState.Saved, model.state.value)
    }

    @Test
    fun cancelNeverCallsTheRepository() {
        val scan = ControlledScan()
        val processing = model(scan)
        processing.onEvent(LabReviewEvent.Cancel)
        assertEquals(LabReviewUiState.Left, processing.state.value)
        assertEquals(1, scan.cancelled)
        val (model, _) = read()
        model.onEvent(LabReviewEvent.SetValue(0, "93"))
        model.onEvent(LabReviewEvent.Cancel)
        assertTrue(model.review().confirmDiscard)
        model.onEvent(LabReviewEvent.Discard)
        assertEquals(LabReviewUiState.Left, model.state.value)
        assertFalse(model.holdsText)
        assertTrue(data.labSaves.isEmpty())
    }

    @Test
    fun aRefusedSaveMapsBackOntoTheRows() {
        val (model, _) = read()
        data.labSaveResult = LabSaveResult.Invalid(rows = mapOf(0 to setOf(LabIssue.ANALYTE_UNKNOWN)))
        model.onEvent(LabReviewEvent.Confirm)
        assertEquals(setOf(LabIssue.ANALYTE_UNKNOWN), model.review().rows[0].saveIssues)
        assertTrue(model.holdsText)
        data.labSaveResult = null
        data.failLabSave = IllegalStateException("closed")
        model.onEvent(LabReviewEvent.SetValue(0, "92"))
        model.onEvent(LabReviewEvent.Confirm)
        assertEquals(LabMessage.SAVE_FAILED, model.review().message)
    }

    @Test
    fun theToggleOffSendsNoText() {
        val (model, _) = read()
        model.onEvent(LabReviewEvent.SetIndexText(false))
        model.onEvent(LabReviewEvent.Confirm)
        assertEquals(null, (data.labSaves.single() as LabReviewSave.FromAttachment).extractedText)
    }

    @Test
    fun noTextFailureAndRetry() {
        val scan = ControlledScan()
        val model = model(scan)
        scan.finish(ScanResult.Failed(ScanFailure.TIMEOUT))
        assertEquals(LabReviewUiState.Failed(ScanFailure.TIMEOUT), model.state.value)
        scan.result = CompletableDeferred()
        model.onEvent(LabReviewEvent.Retry)
        assertEquals(2, scan.calls.size)
        assertEquals(LabReviewUiState.Processing(), model.state.value)
        scan.finish(ScanResult.NoText)
        assertEquals(LabReviewUiState.NoText, model.state.value)
        assertFalse(model.holdsText)
        model.onEvent(LabReviewEvent.Retry)
        assertEquals(2, scan.calls.size)
        model.onEvent(LabReviewEvent.AddByHand)
        assertEquals(1, model.review().rows.size)
    }

    @Test
    fun aMissingRecordOrFileIsGoneAndAFailedLookupIsLocked() {
        assertEquals(LabReviewUiState.Gone, model(ControlledScan(), attachment = "zz").state.value)
        data.records.value = emptyList()
        assertEquals(LabReviewUiState.Gone, model(ControlledScan()).state.value)
        data.failRecord = IOException("synthetic")
        val scan = ControlledScan()
        assertEquals(LabReviewUiState.Failed(ScanFailure.LOCKED), model(scan).state.value)
        assertTrue(scan.calls.isEmpty())
    }

    @Test
    fun editValuesSeedsTheStoredRowsAndReplacesThemAll() {
        data.labResults.value = listOf(LabSamples.stored(0), LabSamples.stored(1, recordId = "other"))
        val scan = ControlledScan()
        val model = model(scan, attachment = null)
        assertTrue(scan.calls.isEmpty())
        assertEquals(1, model.review().rows.size)
        model.onEvent(LabReviewEvent.Confirm)
        assertTrue(data.labSaves.single() is LabReviewSave.EditAll)
        data.failLabResults = IOException("synthetic")
        assertEquals(LabReviewUiState.Failed(ScanFailure.LOCKED), model(scan, attachment = null).state.value)
    }

    @Test
    fun clearingTheModelDropsTheTextAndItsWatcher() {
        val store = ViewModelStore()
        val scan = ControlledScan()
        val model = createdIn(store) { model(scan) }
        scan.finish(ScanResult.Read(LabSamples.mixed, text))
        assertTrue(model.holdsText)
        assertEquals(1, data.watchers)
        store.clear()
        assertFalse(model.holdsText)
        assertEquals(0, data.watchers)
        assertEquals(LabReviewUiState.Closed, model.state.value)
    }

    private sealed interface Step {
        data class Send(val event: LabReviewEvent) : Step

        data object Lock : Step
    }

    private val steps: Arb<Step> = Arb.choice(
        Arb.constant(Step.Lock),
        Arb.element(
            LabReviewEvent.Confirm, LabReviewEvent.Cancel, LabReviewEvent.Discard, LabReviewEvent.KeepEditing,
            LabReviewEvent.AddRow, LabReviewEvent.Retry, LabReviewEvent.AddByHand, LabReviewEvent.DismissMessage,
            LabReviewEvent.SetIndexText(false), LabReviewEvent.SetUseDate(true), LabReviewEvent.ClosePicker,
        ).map { Step.Send(it) },
        Arb.int(0..3).map { Step.Send(LabReviewEvent.ToggleAccept(it)) },
        Arb.int(0..3).map { Step.Send(LabReviewEvent.Remove(it)) },
        Arb.string(0..4).map { Step.Send(LabReviewEvent.SetValue(0, it)) },
        Arb.element("1", "2,5", "x", "").map { Step.Send(LabReviewEvent.SetValue(1, it)) },
    )

    @Test
    fun randomSequencesKeepClosedTerminalAndSaveOnlyAcceptedValidRows() {
        runBlocking { property() }
    }

    private suspend fun property() {
        checkAll(200, Arb.list(steps, 0..25)) { sequence ->
            val fake = FakeRecordsData().apply { records.value = data.records.value }
            val scan = ControlledScan()
            val model = LabReviewViewModel("r1", "a1", fake, scan.scan)
            scan.finish(ScanResult.Read(LabSamples.mixed, text))
            var locked = false
            var savesAtLock = 0
            sequence.forEach { step ->
                when (step) {
                    Step.Lock -> {
                        if (!locked) savesAtLock = fake.labSaves.size
                        locked = true
                        fake.closeVault()
                    }
                    is Step.Send -> model.onEvent(step.event)
                }
                if (locked) {
                    assertEquals(LabReviewUiState.Closed, model.state.value)
                    assertFalse(model.holdsText)
                    assertEquals(savesAtLock, fake.labSaves.size)
                }
            }
            if (sequence.none { it == Step.Send(LabReviewEvent.Confirm) }) assertTrue(fake.labSaves.isEmpty())
            assertTrue(fake.labSaves.size <= 1)
            fake.labSaves.filterIsInstance<LabReviewSave.FromAttachment>().forEach { save ->
                save.rows.forEach { assertTrue(LabResultValidator.check(it).isEmpty()) }
            }
        }
    }
}
