package com.pirlruc.medsilo.ui.records

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.pirlruc.medsilo.data.AttachResult
import com.pirlruc.medsilo.data.files.CaptureFiles
import com.pirlruc.medsilo.data.files.ImportFailure
import com.pirlruc.medsilo.data.files.ImportSource
import com.pirlruc.medsilo.data.files.ThumbnailCache
import com.pirlruc.medsilo.domain.record.MediaType
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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

/** A small synthetic PNG: a flat colour, no content. */
internal fun syntheticPng(width: Int = 600, height: Int = 400): ByteArray {
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF3366AA.toInt()) }
    return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
}

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], application = Application::class)
class RecordDetailViewModelTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val context get() = ApplicationProvider.getApplicationContext<Application>()
    private val data = FakeRecordsData()
    private val imported = mutableListOf<Uri>()
    private val captureDir get() = File(context.cacheDir, "capture")

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        resetFileProviderRoots()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun model(capture: CaptureFiles = CaptureFiles(context, captureDir), cache: ThumbnailCache = ThumbnailCache()): RecordDetailViewModel {
        val loader = ThumbnailLoader(data, cache, Dispatchers.Main)
        val importer: (Uri) -> ImportSource = { uri ->
            imported += uri
            ImportSource(3, null) { byteArrayOf(1, 2, 3).inputStream() }
        }
        return RecordDetailViewModel("r1", data, importer, capture, loader)
    }

    @Test
    fun showsTheRecordWithThumbnailsOfImagesOnly() {
        val png = RecordSamples.attachment("img", type = MediaType.PNG)
        val broken = RecordSamples.attachment("bad", type = MediaType.JPEG)
        val pdf = RecordSamples.attachment("doc")
        data.streams["img"] = syntheticPng()
        data.streams["bad"] = byteArrayOf(1, 2, 3)
        val record = RecordSamples.record(attachments = listOf(pdf, png, broken))
        data.records.value = listOf(record)
        val model = model()
        assertEquals(Load.Ready(record), model.state.value.record)
        assertEquals(setOf("img"), model.state.value.thumbnails.keys)
        assertTrue(model.state.value.thumbnails.getValue("img").width <= ThumbnailLoader.THUMB_SIDE * 2)
        data.records.value = listOf(record.copy(title = "Renamed"))
        assertEquals(setOf("img"), model.state.value.thumbnails.keys)
    }

    @Test
    fun showsTheRecordsLabValuesAndNoneWhenTheyCannotBeRead() {
        data.records.value = listOf(RecordSamples.record())
        val row = com.pirlruc.medsilo.ui.records.lab.LabSamples.stored(0)
        data.labResults.value = listOf(row, row.copy(id = "other", recordId = "r2"))
        assertEquals(listOf(row), model().state.value.labResults)
        data.failLabResults = IllegalStateException("closed")
        assertEquals(emptyList<Any>(), model().state.value.labResults)
    }

    @Test
    fun cachedThumbnailsSkipDecoding() {
        val png = RecordSamples.attachment("img", type = MediaType.PNG)
        val cache = ThumbnailCache()
        val cached = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        cache["img"] = cached
        data.records.value = listOf(RecordSamples.record(attachments = listOf(png)))
        assertEquals(cached, model(cache = cache).state.value.thumbnails["img"])
    }

    @Test
    fun missingAndFailedRecordsAndRetry() {
        val model = model()
        assertEquals(Load.Ready(null), model.state.value.record)
        data.failRecord = IllegalStateException("closed")
        model.onEvent(RecordDetailEvent.Retry)
        assertEquals(Load.Failed, model.state.value.record)
        data.failRecord = null
        data.records.value = listOf(RecordSamples.record())
        model.onEvent(RecordDetailEvent.Retry)
        assertTrue(model.state.value.record is Load.Ready)
    }

    @Test
    fun pickerImportReportsAddedDuplicateAndEveryFailure() {
        data.records.value = listOf(RecordSamples.record())
        val model = model()
        model.onEvent(RecordDetailEvent.Picked(null))
        assertTrue(imported.isEmpty())
        val uri = Uri.parse("content://synthetic/doc")
        model.onEvent(RecordDetailEvent.Picked(uri))
        assertEquals(listOf(uri), imported)
        assertEquals(DetailNotice.Added(false), model.state.value.notice)
        data.attachResult = AttachResult.Added(RecordSamples.attachment("dup"), duplicate = true)
        model.onEvent(RecordDetailEvent.Picked(uri))
        assertEquals(DetailNotice.Added(true), model.state.value.notice)
        ImportFailure.entries.forEach { reason ->
            data.attachResult = AttachResult.Failed(reason)
            model.onEvent(RecordDetailEvent.Picked(uri))
            assertEquals(DetailNotice.ImportFailed(reason), model.state.value.notice)
        }
        model.onEvent(RecordDetailEvent.DismissNotice)
        assertNull(model.state.value.notice)
    }

    @Test
    fun aClosedDatabaseOrCancelledVaultReadsAsLocked() {
        data.records.value = listOf(RecordSamples.record())
        val model = model()
        val uri = Uri.parse("content://synthetic/doc")
        data.failAttach = IllegalStateException("closed")
        model.onEvent(RecordDetailEvent.Picked(uri))
        assertEquals(DetailNotice.ImportFailed(ImportFailure.LOCKED), model.state.value.notice)
        data.failAttach = CancellationException("vault cancelled")
        model.onEvent(RecordDetailEvent.Picked(uri))
        assertEquals(DetailNotice.ImportFailed(ImportFailure.LOCKED), model.state.value.notice)
    }

    @Test
    fun importingIsShownUntilTheImportEnds() {
        val gate = CompletableDeferred<Unit>()
        data.gate = gate
        val model = model()
        model.onEvent(RecordDetailEvent.Picked(Uri.parse("content://synthetic/doc")))
        assertTrue(model.state.value.importing)
        gate.complete(Unit)
        assertFalse(model.state.value.importing)
    }

    @Test
    fun cameraCaptureImportsThenAlwaysDeletesTheTempFile() {
        val model = model()
        model.onEvent(RecordDetailEvent.Captured(true))
        assertTrue(data.attached.isEmpty())
        assertNotNull(model.prepareCapture())
        // A second prepare replaces the first target and deletes its file.
        assertNotNull(model.prepareCapture())
        assertEquals(1, captureDir.listFiles().orEmpty().size)
        captureDir.listFiles()!!.single().writeBytes(syntheticPng())
        model.onEvent(RecordDetailEvent.Captured(true))
        assertEquals(listOf("r1"), data.attached)
        assertEquals(0, captureDir.listFiles().orEmpty().size)
        model.prepareCapture()
        model.onEvent(RecordDetailEvent.Captured(false))
        assertEquals(1, data.attached.size)
        assertEquals(0, captureDir.listFiles().orEmpty().size)
        data.failAttach = IllegalStateException("closed")
        model.prepareCapture()
        model.onEvent(RecordDetailEvent.Captured(true))
        assertEquals(0, captureDir.listFiles().orEmpty().size)
    }

    @Test
    fun cameraFailuresShowANoticeAndLeaveNoFile() {
        val model = model()
        model.prepareCapture()
        model.onEvent(RecordDetailEvent.CameraFailed)
        assertEquals(DetailNotice.CameraUnavailable, model.state.value.notice)
        assertEquals(0, captureDir.listFiles().orEmpty().size)
        model.onEvent(RecordDetailEvent.CameraFailed)
        val outside = model(CaptureFiles(context, folder.newFolder("outside")))
        assertNull(outside.prepareCapture())
        assertEquals(DetailNotice.CameraUnavailable, outside.state.value.notice)
        val notADir = File(folder.newFile("plain"), "capture")
        val unwritable = model(CaptureFiles(context, notADir))
        assertNull(unwritable.prepareCapture())
    }

    @Test
    fun clearingTheModelDeletesAPendingCapture() {
        val store = androidx.lifecycle.ViewModelStore()
        val model = createdIn(store) { model() }
        model.prepareCapture()
        assertEquals(1, captureDir.listFiles().orEmpty().size)
        store.clear()
        assertEquals(0, captureDir.listFiles().orEmpty().size)
        val idle = androidx.lifecycle.ViewModelStore()
        createdIn(idle) { model() }
        idle.clear()
    }

    @Test
    fun deleteAndRemoveAskFirstThenReportOrClose() {
        data.records.value = listOf(RecordSamples.record(attachments = listOf(RecordSamples.attachment("a1"))))
        val model = model()
        model.onEvent(RecordDetailEvent.Confirm)
        assertTrue(data.deleted.isEmpty())
        model.onEvent(RecordDetailEvent.RequestRemove("a1"))
        assertEquals(DetailConfirm.RemoveAttachment("a1"), model.state.value.confirm)
        model.onEvent(RecordDetailEvent.DismissConfirm)
        assertNull(model.state.value.confirm)
        model.onEvent(RecordDetailEvent.RequestRemove("a1"))
        model.onEvent(RecordDetailEvent.Confirm)
        assertEquals(listOf("a1"), data.removed)
        assertNull(model.state.value.notice)
        assertFalse(model.state.value.closed)
        data.deleteOk = false
        model.onEvent(RecordDetailEvent.RequestRemove("a1"))
        model.onEvent(RecordDetailEvent.Confirm)
        assertEquals(DetailNotice.DeleteFailed, model.state.value.notice)
        model.onEvent(RecordDetailEvent.RequestDelete)
        assertEquals(DetailConfirm.DeleteRecord, model.state.value.confirm)
        model.onEvent(RecordDetailEvent.Confirm)
        assertFalse(model.state.value.closed)
        data.failDelete = IllegalStateException("closed")
        model.onEvent(RecordDetailEvent.RequestDelete)
        model.onEvent(RecordDetailEvent.Confirm)
        assertEquals(DetailNotice.DeleteFailed, model.state.value.notice)
        data.failDelete = null
        data.deleteOk = true
        model.onEvent(RecordDetailEvent.RequestDelete)
        model.onEvent(RecordDetailEvent.Confirm)
        assertTrue(model.state.value.closed)
        assertEquals(listOf("r1", "r1"), data.deleted)
    }

    @Test
    fun aClosedVaultDropsTheRecordLabRowsAndThumbnailsAndIgnoresLateEmissions() {
        val png = RecordSamples.attachment("img", type = MediaType.PNG)
        data.streams["img"] = syntheticPng()
        data.records.value = listOf(RecordSamples.record(attachments = listOf(png)))
        val row = com.pirlruc.medsilo.ui.records.lab.LabSamples.stored(0)
        data.labResults.value = listOf(row)
        val model = model()
        assertTrue(model.state.value.thumbnails.isNotEmpty() && model.state.value.labResults.isNotEmpty())
        data.closeVault()
        val wiped = model.state.value
        assertEquals(RecordDetailUiState(wiped = true), wiped)
        data.records.value = listOf(RecordSamples.record(title = "Late"))
        data.labResults.value = listOf(row, row.copy(id = "late"))
        model.onEvent(RecordDetailEvent.RequestDelete)
        model.onEvent(RecordDetailEvent.Retry)
        assertEquals(wiped, model.state.value)
        assertTrue(data.deleted.isEmpty())
    }

    @Test
    fun clearingTheDetailViewModelDisposesTheWatcher() {
        val store = androidx.lifecycle.ViewModelStore()
        createdIn(store) { model() }
        assertEquals(1, data.watchers)
        store.clear()
        assertEquals(0, data.watchers)
    }
}
