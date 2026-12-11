package com.pirlruc.medsilo.ui.records.lab

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pirlruc.medsilo.data.ocr.ScanFailure
import com.pirlruc.medsilo.data.ocr.ScanResult
import com.pirlruc.medsilo.domain.lab.LabResult
import com.pirlruc.medsilo.domain.record.AttachmentInfo
import com.pirlruc.medsilo.domain.record.MedicalRecord
import com.pirlruc.medsilo.ui.records.RecordsData
import com.pirlruc.medsilo.ui.records.guarded
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Reads an attachment's lab values on the device; production passes `LabScanner.scan`. */
typealias LabScan = suspend (info: AttachmentInfo, onPage: (page: Int, pages: Int) -> Unit) -> ScanResult

/**
 * Review and confirm lab values (CUI-ARCH-001), read from attachment [attachmentId] of record [recordId], or, when
 * [attachmentId] is null, the record's stored rows ("Edit values").
 *
 * Health data is held in memory only: no `SavedStateHandle`, nothing `Parcelable`, nothing logged. The recognised
 * report text sits in a private reference, never in [state]. When the vault closes the state becomes
 * [LabReviewUiState.Closed] for good, the text is dropped, and any late result is ignored.
 */
class LabReviewViewModel(
    private val recordId: String,
    private val attachmentId: String?,
    private val data: RecordsData,
    private val scan: LabScan,
) : ViewModel() {
    private val _state = MutableStateFlow(LabReviewReducer.start(attachmentId))
    val state: StateFlow<LabReviewUiState> = _state.asStateFlow()

    private val text = AtomicReference<String?>(null)

    @Volatile
    private var job: Job? = null

    /** Wipes the review when the vault closes. Declared after the fields [wipe] touches, before [init]. */
    private val closeHandle: DisposableHandle = data.onVaultClosed(::wipe)

    init {
        if (attachmentId == null) seed() else read()
    }

    /** True once the recognised text is held; for tests that prove the wipe. */
    internal val holdsText: Boolean get() = text.get() != null

    fun onEvent(event: LabReviewEvent) {
        val (before, after) = dispatch(event)
        when {
            event == LabReviewEvent.Confirm && before is LabReviewUiState.Review && after is LabReviewUiState.Saving -> save(after.form)
            event == LabReviewEvent.Retry && before is LabReviewUiState.Failed && after is LabReviewUiState.Processing -> read()
            after == LabReviewUiState.Left && before != after -> leave()
        }
    }

    /** Runs on the vault dispatcher, so it only swaps references: the state first, then the text, then the work. */
    private fun wipe() {
        _state.value = LabReviewUiState.Closed
        text.set(null)
        job?.cancel()
    }

    /** Applies [action] through the reducer unless the review was wiped. Returns the state before and after. */
    private fun dispatch(action: LabReviewAction): Pair<LabReviewUiState, LabReviewUiState> {
        while (true) {
            val before = _state.value
            val after = if (before == LabReviewUiState.Closed) before else LabReviewReducer.reduce(before, action, recordId, attachmentId)
            if (_state.compareAndSet(before, after)) return before to after
        }
    }

    private fun read() {
        val id = attachmentId ?: return
        job = viewModelScope.launch {
            val found = data.observeRecord(recordId).map<MedicalRecord?, Found?> { Found(it) }.catch { emit(null) }.first()
            val record = found?.record
            val info = record?.attachments?.firstOrNull { it.id == id }
            if (record == null || info == null) {
                dispatch(if (found == null) LabReviewResult.ScanFailed(ScanFailure.LOCKED) else LabReviewResult.Gone)
                return@launch
            }
            val result = scan(info) { page, pages -> dispatch(LabReviewResult.Progress(page, pages)) }
            dispatch(outcome(result, record))
        }
    }

    /** A finished record lookup; [record] null means the record is gone. */
    private class Found(val record: MedicalRecord?)

    private fun outcome(result: ScanResult, record: MedicalRecord): LabReviewResult = when (result) {
        is ScanResult.Read -> {
            hold(result.text)
            LabReviewResult.Read(result.report, record)
        }
        ScanResult.NoText -> LabReviewResult.NoText
        is ScanResult.Failed -> LabReviewResult.ScanFailed(result.reason)
    }

    /** Keeps [value] unless the vault closed meanwhile: a wipe that ran before or during this leaves nothing behind. */
    private fun hold(value: String) {
        text.set(value)
        if (_state.value == LabReviewUiState.Closed) text.set(null)
    }

    private fun seed() {
        job = viewModelScope.launch {
            val rows = data.observeLabResults(recordId).map<List<LabResult>, List<LabResult>?> { it }.catch { emit(null) }.first()
            dispatch(rows?.let { LabReviewResult.Seeded(it) } ?: LabReviewResult.ScanFailed(ScanFailure.LOCKED))
        }
    }

    private fun save(form: LabReviewForm) {
        val request = LabRows.request(form, text.get())
        viewModelScope.launch {
            val result = guarded { data.saveLabReview(request) }
            dispatch(LabReviewResult.SaveDone(result))
            if (_state.value == LabReviewUiState.Saved) text.set(null)
        }
    }

    private fun leave() {
        job?.cancel()
        text.set(null)
    }

    override fun onCleared() {
        closeHandle.dispose()
        text.set(null)
    }
}
