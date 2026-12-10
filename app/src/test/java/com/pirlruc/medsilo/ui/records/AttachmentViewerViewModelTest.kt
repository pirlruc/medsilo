package com.pirlruc.medsilo.ui.records

import android.app.Application
import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import com.pirlruc.medsilo.data.files.PdfPages
import com.pirlruc.medsilo.domain.record.MediaType
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Pages that render a blank bitmap, or fail for [failing] pages. */
internal class FakePages(override val pageCount: Int, private val failing: Set<Int> = emptySet()) : PdfPages {
    var closed = 0
    val rendered = mutableListOf<Int>()
    var gate: CompletableDeferred<Unit>? = null

    override suspend fun render(index: Int, widthPx: Int): Bitmap? {
        gate?.await()
        rendered += index
        return if (index in failing) null else Bitmap.createBitmap(4, 6, Bitmap.Config.ARGB_8888)
    }

    val longSides = mutableListOf<Pair<Int, Int>>()
    val bitmaps = mutableListOf<Bitmap>()

    override suspend fun renderLongSide(index: Int, longSidePx: Int): Bitmap? {
        gate?.await()
        longSides += index to longSidePx
        return if (index in failing) null else Bitmap.createBitmap(4, 6, Bitmap.Config.ARGB_8888).also { bitmaps += it }
    }

    override suspend fun close() {
        closed += 1
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], application = Application::class)
class AttachmentViewerViewModelTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val dispatcher = UnconfinedTestDispatcher()
    private val data = FakeRecordsData()
    private var pages: FakePages? = FakePages(3)
    private var openGate: CompletableDeferred<Unit>? = null
    private val opened = mutableListOf<ParcelFileDescriptor>()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        data.pdf = { ParcelFileDescriptor.open(File(folder.root, "f").apply { writeText("x") }, ParcelFileDescriptor.MODE_READ_ONLY) }
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun model(attachmentId: String = "doc") = AttachmentViewerViewModel(
        "r1",
        attachmentId,
        data,
        dispatcher,
        { descriptor ->
            openGate?.await()
            opened += descriptor
            pages
        },
        widthPx = 100,
        cleanup = CoroutineScope(dispatcher),
    )

    private fun withFiles(vararg infos: com.pirlruc.medsilo.domain.record.AttachmentInfo) {
        data.records.value = listOf(RecordSamples.record(attachments = infos.toList()))
    }

    @Test
    fun anImageIsDecodedAndKeptAcrossStop() {
        withFiles(RecordSamples.attachment("img", type = MediaType.PNG))
        data.streams["img"] = syntheticPng()
        val model = model("img")
        val content = model.state.value.content
        assertTrue(content is ViewerContent.Image)
        assertEquals(MediaType.PNG, model.state.value.mediaType)
        model.onEvent(AttachmentViewerEvent.Stop)
        assertEquals(content, model.state.value.content)
        model.onEvent(AttachmentViewerEvent.Start)
        assertEquals(content, model.state.value.content)
    }

    @Test
    fun anUndecodableImageFailsAndRetryRecovers() {
        withFiles(RecordSamples.attachment("img", type = MediaType.JPEG))
        data.streams["img"] = byteArrayOf(9, 9, 9)
        val model = model("img")
        assertEquals(ViewerContent.Failed, model.state.value.content)
        data.streams["img"] = syntheticPng()
        model.onEvent(AttachmentViewerEvent.Retry)
        assertTrue(model.state.value.content is ViewerContent.Image)
    }

    @Test
    fun missingRecordOrFileOrUnreadableRecord() {
        assertEquals(ViewerContent.Missing, model().state.value.content)
        withFiles(RecordSamples.attachment("other"))
        assertEquals(ViewerContent.Missing, model().state.value.content)
        data.failRecord = IllegalStateException("closed")
        assertEquals(ViewerContent.Missing, model().state.value.content)
        assertNull(model().state.value.mediaType)
    }

    @Test
    fun pdfPagesTurnWithinBoundsAndRenderFailuresShow() {
        withFiles(RecordSamples.attachment("doc"))
        pages = FakePages(3, failing = setOf(2))
        val model = model()
        assertEquals(0, (model.state.value.content as ViewerContent.Pdf).page)
        model.onEvent(AttachmentViewerEvent.PreviousPage)
        assertEquals(0, (model.state.value.content as ViewerContent.Pdf).page)
        model.onEvent(AttachmentViewerEvent.NextPage)
        val second = model.state.value.content as ViewerContent.Pdf
        assertEquals(1 to 3, second.page to second.pageCount)
        model.onEvent(AttachmentViewerEvent.NextPage)
        assertEquals(ViewerContent.Failed, model.state.value.content)
        model.onEvent(AttachmentViewerEvent.NextPage)
        assertEquals(listOf(0, 1, 2), pages!!.rendered)
    }

    @Test
    fun aTurnShowsThePageLoadingAndTheLastPageStops() {
        withFiles(RecordSamples.attachment("doc"))
        val open = FakePages(2)
        pages = open
        val model = model()
        open.gate = CompletableDeferred()
        model.onEvent(AttachmentViewerEvent.NextPage)
        assertNull((model.state.value.content as ViewerContent.Pdf).bitmap)
        open.gate!!.complete(Unit)
        model.onEvent(AttachmentViewerEvent.NextPage)
        assertEquals(1, (model.state.value.content as ViewerContent.Pdf).page)
    }

    @Test
    fun stopClosesThePdfAndStartReopensOnTheSamePage() {
        withFiles(RecordSamples.attachment("doc"))
        val first = FakePages(3)
        pages = first
        val model = model()
        model.onEvent(AttachmentViewerEvent.NextPage)
        model.onEvent(AttachmentViewerEvent.Start)
        model.onEvent(AttachmentViewerEvent.Stop)
        assertEquals(1, first.closed)
        assertEquals(ViewerContent.Loading, model.state.value.content)
        model.onEvent(AttachmentViewerEvent.NextPage)
        val second = FakePages(3)
        pages = second
        model.onEvent(AttachmentViewerEvent.Start)
        assertEquals(1, (model.state.value.content as ViewerContent.Pdf).page)
        model.onEvent(AttachmentViewerEvent.Retry)
        assertEquals(1, second.closed)
    }

    @Test
    fun pdfFailuresDiscardEverything() {
        withFiles(RecordSamples.attachment("doc"))
        data.pdf = { null }
        assertEquals(ViewerContent.Failed, model().state.value.content)
        data.failPdf = IllegalStateException("closed")
        assertEquals(ViewerContent.Failed, model().state.value.content)
        data.failPdf = null
        data.pdf = { ParcelFileDescriptor.open(File(folder.root, "g").apply { writeText("x") }, ParcelFileDescriptor.MODE_READ_ONLY) }
        pages = null
        assertEquals(ViewerContent.Failed, model().state.value.content)
        val empty = FakePages(0)
        pages = empty
        assertEquals(ViewerContent.Failed, model().state.value.content)
        val broken = FakePages(2, failing = setOf(0))
        pages = broken
        assertEquals(ViewerContent.Failed, model().state.value.content)
    }

    @Test
    fun pagesOpenedAfterAStopAreClosedAtOnce() {
        withFiles(RecordSamples.attachment("doc"))
        val late = FakePages(2)
        pages = late
        openGate = CompletableDeferred()
        val model = model()
        model.onEvent(AttachmentViewerEvent.Stop)
        openGate!!.complete(Unit)
        assertEquals(1, late.closed)
        assertEquals(ViewerContent.Loading, model.state.value.content)
    }

    @Test
    fun clearingTheModelClosesThePdf() {
        withFiles(RecordSamples.attachment("doc"))
        val open = FakePages(1)
        pages = open
        val store = androidx.lifecycle.ViewModelStore()
        createdIn(store) { model() }
        store.clear()
        assertEquals(1, open.closed)
    }

    @Test
    fun aClosedVaultDropsTheDecodedImageAndStaysClosed() {
        withFiles(RecordSamples.attachment("img", type = MediaType.PNG))
        data.streams["img"] = syntheticPng()
        val model = model("img")
        assertTrue(model.state.value.content is ViewerContent.Image)
        data.closeVault()
        assertEquals(AttachmentViewerUiState(ViewerContent.Closed), model.state.value)
        model.onEvent(AttachmentViewerEvent.Retry)
        model.onEvent(AttachmentViewerEvent.Start)
        model.onEvent(AttachmentViewerEvent.Stop)
        model.onEvent(AttachmentViewerEvent.NextPage)
        assertEquals(ViewerContent.Closed, model.state.value.content)
    }

    @Test
    fun aClosedVaultReleasesAnOpenPdfAndIgnoresALateRender() {
        withFiles(RecordSamples.attachment("doc"))
        val open = checkNotNull(pages)
        val model = model()
        assertTrue(model.state.value.content is ViewerContent.Pdf)
        open.gate = CompletableDeferred()
        model.onEvent(AttachmentViewerEvent.NextPage)
        data.closeVault()
        assertEquals(1, open.closed)
        open.gate?.complete(Unit)
        assertEquals(ViewerContent.Closed, model.state.value.content)
        assertEquals(1, open.closed)
    }

    @Test
    fun aVaultThatClosesWhileThePdfOpensLeavesNothingOpen() {
        withFiles(RecordSamples.attachment("doc"))
        val late = checkNotNull(pages)
        val gate = CompletableDeferred<Unit>()
        openGate = gate
        val model = model()
        data.closeVault()
        gate.complete(Unit)
        assertEquals(ViewerContent.Closed, model.state.value.content)
        assertEquals(1, late.closed)
    }

    @Test
    fun anAlreadyClosedVaultOpensNothing() {
        withFiles(RecordSamples.attachment("img", type = MediaType.PNG))
        data.streams["img"] = syntheticPng()
        data.closeVault()
        val model = model("img")
        data.closeVault()
        assertEquals(ViewerContent.Closed, model.state.value.content)
    }

    @Test
    fun clearingTheViewModelDisposesTheWatcher() {
        withFiles(RecordSamples.attachment("img", type = MediaType.PNG))
        data.streams["img"] = syntheticPng()
        val store = androidx.lifecycle.ViewModelStore()
        val model = createdIn(store) { model("img") }
        assertEquals(1, data.watchers)
        store.clear()
        assertEquals(0, data.watchers)
        assertTrue(model.state.value.content is ViewerContent.Closed || model.state.value.content is ViewerContent.Image)
    }
}
