package com.pirlruc.medsilo.ui.records

import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pirlruc.medsilo.data.AttachResult
import com.pirlruc.medsilo.data.files.CaptureFiles
import com.pirlruc.medsilo.data.files.ImportFailure
import com.pirlruc.medsilo.data.files.ImportSource
import com.pirlruc.medsilo.domain.lab.LabResult
import com.pirlruc.medsilo.domain.record.MedicalRecord
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** A one-line message under the record. None carries a name or content. */
sealed interface DetailNotice {
    data class Added(val duplicate: Boolean) : DetailNotice

    data class ImportFailed(val reason: ImportFailure) : DetailNotice

    data object DeleteFailed : DetailNotice

    data object CameraUnavailable : DetailNotice
}

/** A destructive action waiting for confirmation in a dialog. */
sealed interface DetailConfirm {
    data object DeleteRecord : DetailConfirm

    data class RemoveAttachment(val attachmentId: String) : DetailConfirm
}

data class RecordDetailUiState(
    /** `Ready(null)` means the record does not exist (any more). */
    val record: Load<MedicalRecord?> = Load.Loading,
    val thumbnails: Map<String, Bitmap> = emptyMap(),
    val importing: Boolean = false,
    val confirm: DetailConfirm? = null,
    val notice: DetailNotice? = null,
    /** The record was deleted here; the screen leaves. */
    val closed: Boolean = false,
    /** Confirmed lab values of the record, by display order. */
    val labResults: List<LabResult> = emptyList(),
    /** The vault closed (lock, eviction, person switch): record, lab rows and thumbnails were dropped. Terminal. */
    val wiped: Boolean = false,
)

sealed interface RecordDetailEvent {
    data object RequestDelete : RecordDetailEvent

    data class RequestRemove(val attachmentId: String) : RecordDetailEvent

    data object DismissConfirm : RecordDetailEvent

    data object Confirm : RecordDetailEvent

    /** The document picker returned; null when it was cancelled. */
    data class Picked(val uri: Uri?) : RecordDetailEvent

    /** The camera returned; [saved] is its result. */
    data class Captured(val saved: Boolean) : RecordDetailEvent

    /** No camera app could be started for the prepared target. */
    data object CameraFailed : RecordDetailEvent

    data object DismissNotice : RecordDetailEvent

    data object Retry : RecordDetailEvent
}

/** One record with its files: import from picker or camera, remove, delete (CUI-ARCH-001). */
class RecordDetailViewModel(
    private val recordId: String,
    private val data: RecordsData,
    private val importer: (Uri) -> ImportSource,
    private val capture: CaptureFiles,
    private val thumbnails: ThumbnailLoader,
) : ViewModel() {
    private val retries = MutableStateFlow(0)
    private val requested = mutableSetOf<String>()
    private var target: CaptureFiles.Target? = null
    private val _state = MutableStateFlow(RecordDetailUiState())
    val state: StateFlow<RecordDetailUiState> = _state.asStateFlow()

    /**
     * Drops the record, lab rows and thumbnails when the vault closes (the bitmaps are dropped, not recycled: the screen
     * may still be drawing one). Declared before [init] so an already-closed vault wipes at once.
     */
    private val closeHandle: DisposableHandle = data.onVaultClosed { _state.value = RecordDetailUiState(wiped = true) }

    /** Applies [change] unless the screen was wiped: a wiped screen never comes back and late results are ignored. */
    private fun settle(change: (RecordDetailUiState) -> RecordDetailUiState) {
        _state.update { if (it.wiped) it else change(it) }
    }

    init {
        viewModelScope.launch {
            retries.collectLatest {
                data.observeRecord(recordId)
                    .map<MedicalRecord?, Load<MedicalRecord?>> { Load.Ready(it) }
                    .onStart { emit(Load.Loading) }
                    .catch { emit(Load.Failed) }
                    .collect { load ->
                        settle { it.copy(record = load) }
                        if (load is Load.Ready) load.value?.let(::loadThumbnails)
                    }
            }
        }
        viewModelScope.launch {
            data.observeLabResults(recordId)
                .catch { emit(emptyList()) }
                .collect { rows -> settle { it.copy(labResults = rows) } }
        }
    }

    fun onEvent(event: RecordDetailEvent) {
        when (event) {
            RecordDetailEvent.RequestDelete, is RecordDetailEvent.RequestRemove, RecordDetailEvent.DismissConfirm ->
                settle { it.copy(confirm = confirmFor(event)) }
            RecordDetailEvent.Confirm -> confirm()
            is RecordDetailEvent.Picked -> event.uri?.let { uri -> attach { importer(uri) } }
            is RecordDetailEvent.Captured -> captured(event.saved)
            RecordDetailEvent.CameraFailed -> cameraFailed()
            RecordDetailEvent.DismissNotice -> settle { it.copy(notice = null) }
            RecordDetailEvent.Retry -> retries.update { it + 1 }
        }
    }

    private fun confirmFor(event: RecordDetailEvent): DetailConfirm? = when (event) {
        RecordDetailEvent.RequestDelete -> DetailConfirm.DeleteRecord
        is RecordDetailEvent.RequestRemove -> DetailConfirm.RemoveAttachment(event.attachmentId)
        else -> null
    }

    /** A file for the camera to write, or null (with a notice) when none could be made. */
    fun prepareCapture(): Uri? {
        target?.let(capture::finish)
        target = try {
            capture.newTarget()
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            // FileProvider refuses a path outside its configured roots.
            null
        }
        if (target == null) settle { it.copy(notice = DetailNotice.CameraUnavailable) }
        return target?.uri
    }

    private fun captured(saved: Boolean) {
        val pending = target ?: return
        target = null
        if (!saved) {
            capture.finish(pending)
            return
        }
        attach(after = { capture.finish(pending) }) { capture.source(pending) }
    }

    private fun cameraFailed() {
        target?.let(capture::finish)
        target = null
        settle { it.copy(notice = DetailNotice.CameraUnavailable) }
    }

    private fun attach(after: () -> Unit = {}, source: () -> ImportSource) {
        settle { it.copy(importing = true, notice = null) }
        viewModelScope.launch {
            val result = try {
                guarded { data.attach(recordId, source()) } ?: AttachResult.Failed(ImportFailure.LOCKED)
            } finally {
                after()
            }
            val notice = when (result) {
                is AttachResult.Added -> DetailNotice.Added(result.duplicate)
                is AttachResult.Failed -> DetailNotice.ImportFailed(result.reason)
            }
            settle { it.copy(importing = false, notice = notice) }
        }
    }

    private fun confirm() {
        val pending = _state.value.confirm ?: return
        settle { it.copy(confirm = null) }
        viewModelScope.launch {
            val ok = when (pending) {
                DetailConfirm.DeleteRecord -> guarded { data.deleteRecord(recordId) }
                is DetailConfirm.RemoveAttachment -> guarded { data.removeAttachment(pending.attachmentId) }
            } == true
            settle {
                when {
                    !ok -> it.copy(notice = DetailNotice.DeleteFailed)
                    pending == DetailConfirm.DeleteRecord -> it.copy(closed = true)
                    else -> it
                }
            }
        }
    }

    private fun loadThumbnails(record: MedicalRecord) {
        record.attachments.filter { it.mediaType.isImage && requested.add(it.id) }.forEach { info ->
            viewModelScope.launch {
                val bitmap = thumbnails.load(info) ?: return@launch
                settle { it.copy(thumbnails = it.thumbnails + (info.id to bitmap)) }
            }
        }
    }

    override fun onCleared() {
        closeHandle.dispose()
        target?.let(capture::finish)
        target = null
    }
}

/**
 * Runs a repository call, mapping "the database closed under us" (lock or person switch) to null.
 * A cancellation of the caller itself is rethrown.
 */
internal suspend fun <T> guarded(block: suspend () -> T): T? = try {
    block()
} catch (_: IllegalStateException) {
    null
} catch (_: CancellationException) {
    // The vault scope was cancelled, not this coroutine: ensureActive() rethrows only in the second case.
    currentCoroutineContext().ensureActive()
    null
}
