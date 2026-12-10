package com.pirlruc.medsilo.ui.records

import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pirlruc.medsilo.data.files.PdfPages
import com.pirlruc.medsilo.data.files.SampledDecoder
import com.pirlruc.medsilo.domain.record.AttachmentInfo
import com.pirlruc.medsilo.domain.record.MediaType
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface ViewerContent {
    data object Loading : ViewerContent

    /** The record or the file was removed. */
    data object Missing : ViewerContent

    /** Decrypting, decoding, or rendering failed; partial output was discarded. */
    data object Failed : ViewerContent

    data class Image(val bitmap: Bitmap) : ViewerContent

    /** Page [page] (0-based) of [pageCount]; [bitmap] is null while that page renders. */
    data class Pdf(val pageCount: Int, val page: Int, val bitmap: Bitmap?) : ViewerContent
}

data class AttachmentViewerUiState(val content: ViewerContent = ViewerContent.Loading, val mediaType: MediaType? = null)

sealed interface AttachmentViewerEvent {
    data object NextPage : AttachmentViewerEvent

    data object PreviousPage : AttachmentViewerEvent

    data object Retry : AttachmentViewerEvent

    /** The screen came back to the foreground. */
    data object Start : AttachmentViewerEvent

    /** The screen went to the background: the PDF renderer and its descriptor are closed. */
    data object Stop : AttachmentViewerEvent
}

/** Opens one attachment: images by sampled decode, PDFs page by page (CUI-ARCH-001). */
class AttachmentViewerViewModel(
    private val recordId: String,
    private val attachmentId: String,
    private val data: RecordsData,
    private val io: CoroutineDispatcher,
    private val openPages: suspend (ParcelFileDescriptor) -> PdfPages?,
    private val widthPx: Int,
    private val cleanup: CoroutineScope = CoroutineScope(SupervisorJob()),
) : ViewModel() {
    private val _state = MutableStateFlow(AttachmentViewerUiState())
    val state: StateFlow<AttachmentViewerUiState> = _state.asStateFlow()
    private var job: Job? = null
    private var pages: PdfPages? = null
    private var page = 0
    private var stopped = false

    init {
        open()
    }

    fun onEvent(event: AttachmentViewerEvent) {
        when (event) {
            AttachmentViewerEvent.NextPage -> turn(+1)
            AttachmentViewerEvent.PreviousPage -> turn(-1)
            AttachmentViewerEvent.Retry -> open()
            AttachmentViewerEvent.Start -> if (stopped) {
                stopped = false
                open()
            }
            AttachmentViewerEvent.Stop -> stop()
        }
    }

    private fun open() {
        job?.cancel()
        releasePages()
        _state.update { it.copy(content = ViewerContent.Loading) }
        job = viewModelScope.launch {
            val info = find()
            _state.update { it.copy(mediaType = info?.mediaType) }
            val content = when {
                info == null -> ViewerContent.Missing
                info.mediaType.isImage -> decodeImage(info)
                else -> openPdf(info)
            }
            _state.update { it.copy(content = content) }
        }
    }

    private suspend fun find(): AttachmentInfo? = data.observeRecord(recordId)
        .map { record -> record?.attachments?.firstOrNull { it.id == attachmentId } }
        .catch { emit(null) }
        .first()

    private suspend fun decodeImage(info: AttachmentInfo): ViewerContent {
        val bitmap = withContext(io) { SampledDecoder.decode({ data.openStream(info) }, IMAGE_SIDE) }
        return bitmap?.let { ViewerContent.Image(it) } ?: ViewerContent.Failed
    }

    private suspend fun openPdf(info: AttachmentInfo): ViewerContent {
        val opened = withContext(NonCancellable) {
            guarded { data.openPdf(info) }?.let { openPages(it) }
        }
        if (opened == null) return ViewerContent.Failed
        if (!currentCoroutineContext().isActive) {
            release(opened)
            return ViewerContent.Loading
        }
        pages = opened
        if (opened.pageCount <= 0) return ViewerContent.Failed
        page = page.coerceIn(0, opened.pageCount - 1)
        return rendered(opened)
    }

    private suspend fun rendered(open: PdfPages): ViewerContent =
        open.render(page, widthPx)?.let { ViewerContent.Pdf(open.pageCount, page, it) } ?: ViewerContent.Failed

    private fun turn(delta: Int) {
        val open = pages ?: return
        val current = _state.value.content as? ViewerContent.Pdf ?: return
        val next = current.page + delta
        if (next !in 0 until current.pageCount) return
        page = next
        _state.update { it.copy(content = current.copy(page = next, bitmap = null)) }
        job?.cancel()
        job = viewModelScope.launch {
            val content = rendered(open)
            _state.update { it.copy(content = content) }
        }
    }

    /** A decoded image stays; anything else is dropped and reopened on [AttachmentViewerEvent.Start]. */
    private fun stop() {
        if (_state.value.content is ViewerContent.Image) return
        stopped = true
        job?.cancel()
        releasePages()
        _state.update { it.copy(content = ViewerContent.Loading) }
    }

    private fun releasePages() {
        pages?.let(::release)
        pages = null
    }

    private fun release(open: PdfPages) {
        cleanup.launch { open.close() }
    }

    override fun onCleared() {
        releasePages()
    }

    companion object {
        const val IMAGE_SIDE: Int = 2048
    }
}
