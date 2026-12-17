package com.pirlruc.medsilo.ui.records

import android.app.Application
import android.content.ActivityNotFoundException
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import com.pirlruc.medsilo.data.AttachResult
import com.pirlruc.medsilo.data.LabReviewSave
import com.pirlruc.medsilo.data.csv.FakeCsvFiles
import com.pirlruc.medsilo.data.files.CaptureFiles
import com.pirlruc.medsilo.data.files.ImportSource
import com.pirlruc.medsilo.data.files.ThumbnailCache
import com.pirlruc.medsilo.data.health.FakeHealthReader
import com.pirlruc.medsilo.data.ocr.FakeRecognizer
import com.pirlruc.medsilo.data.ocr.LabScanner
import com.pirlruc.medsilo.data.ocr.PageRasterizer
import com.pirlruc.medsilo.domain.record.MediaType
import com.pirlruc.medsilo.domain.record.RecordDetails
import com.pirlruc.medsilo.ui.appointments.FakeAppointmentsData
import com.pirlruc.medsilo.ui.medication.FakeMedicationData
import com.pirlruc.medsilo.ui.readings.FakeReadingsData
import com.pirlruc.medsilo.ui.records.lab.LabSamples
import com.pirlruc.medsilo.ui.records.lab.LabTags
import com.pirlruc.medsilo.ui.reminders.FakeReminderAccess
import com.pirlruc.medsilo.ui.theme.MedsiloTheme
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The whole records section on fake data, with the picker and camera answered in-process. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], application = Application::class, qualifiers = "w411dp-h1600dp")
class RecordsHostTest {
    @get:Rule
    val compose = createComposeRule()

    private val context get() = ApplicationProvider.getApplicationContext<Application>()
    private val data = FakeRecordsData()
    private val external = mutableListOf<Boolean>()
    private val launched = mutableListOf<String>()
    private var exits = 0
    private var noActivity = false

    private val registry = object : ActivityResultRegistry() {
        override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
            if (noActivity) throw ActivityNotFoundException()
            when (contract) {
                is ActivityResultContracts.OpenDocument -> {
                    launched += (input as Array<*>).joinToString()
                    dispatchResult(requestCode, Uri.parse("content://synthetic/report"))
                }
                is ActivityResultContracts.TakePicture -> {
                    launched += "camera"
                    dispatchResult(requestCode, true)
                }
                else -> error("unexpected contract")
            }
        }
    }

    private val lifecycle = object : LifecycleOwner {
        val registry = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
        override val lifecycle: Lifecycle get() = registry
    }

    @Before
    fun setUp() {
        resetFileProviderRoots()
    }

    private fun session(key: Any = data) = RecordsSession(
        key = key,
        personId = "default",
        data = data,
        importer = { ImportSource(3, null) { byteArrayOf(1, 2, 3).inputStream() } },
        capture = CaptureFiles(context, File(context.cacheDir, "capture")),
        thumbnails = ThumbnailCache(),
        scanner = LabScanner(data, PageRasterizer(data, Dispatchers.IO) { null }, FakeRecognizer(), Semaphore(1)),
        readings = FakeReadingsData(),
        health = FakeHealthReader(),
        csvFiles = FakeCsvFiles(),
        medications = FakeMedicationData(),
        reminderAccess = FakeReminderAccess(),
        appointments = FakeAppointmentsData(),
    )

    private fun show(session: () -> RecordsSession?) {
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = registry
        }
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner, LocalLifecycleOwner provides lifecycle) {
                MedsiloTheme { RecordsHost(session(), "Synthetic", { external += it }) { exits += 1 } }
            }
        }
    }

    private fun click(tag: String) {
        compose.onNodeWithTag(tag).performClick()
        compose.waitForIdle()
    }

    private fun exists(tag: String) = compose.onNodeWithTag(tag).assertExists()

    @Test
    fun createAttachViewAndDeleteARecord() {
        show { session() }
        exists(RecordsTags.EMPTY)
        click(RecordsTags.ADD)
        compose.onNodeWithTag(RecordsTags.field(FormField.TITLE)).performTextInput("Synthetic visit")
        click(RecordsTags.SAVE)
        exists(RecordsTags.DETAIL)
        click(RecordsTags.ADD_FILE)
        assertEquals(listOf("application/pdf, image/jpeg, image/png, image/heif"), launched)
        exists(RecordsTags.NOTICE)
        click(RecordsTags.TAKE_PHOTO)
        assertEquals(listOf(true, false, true, false), external)
        assertEquals(listOf("created", "created"), data.attached)
        val pdf = RecordSamples.attachment("a1", recordId = "created")
        data.records.value = data.records.value.map { it.copy(attachments = listOf(pdf)) }
        compose.waitForIdle()
        click(RecordsTags.attachment("a1"))
        exists(RecordsTags.VIEWER)
        exists(RecordsTags.ERROR)
        click(RecordsTags.BACK)
        click(RecordsTags.EDIT)
        exists(RecordsTags.FORM)
        click(RecordsTags.SAVE)
        exists(RecordsTags.DETAIL)
        click(RecordsTags.DELETE)
        click(RecordsTags.CONFIRM_YES)
        exists(RecordsTags.EMPTY)
        click(RecordsTags.BACK)
        assertEquals(1, exits)
    }

    @Test
    fun noPickerOrCameraAppLeavesTheAppUnlockedAndSaysSo() {
        data.records.value = listOf(RecordSamples.record())
        noActivity = true
        show { session() }
        click(RecordsTags.row("r1"))
        click(RecordsTags.ADD_FILE)
        click(RecordsTags.TAKE_PHOTO)
        exists(RecordsTags.NOTICE)
        assertEquals(listOf(true, false, true, false), external)
        assertTrue(data.attached.isEmpty())
        assertEquals(0, File(context.cacheDir, "capture").listFiles().orEmpty().size)
    }

    private fun waitFor(tag: String) {
        compose.waitUntil(5_000) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    @Config(shadows = [ShadowPdfRenderer::class])
    fun theViewerClosesItsPdfOnStopAndReopensOnStart() {
        ShadowPdfRenderer.reset()
        val pdf = RecordSamples.attachment("doc")
        val image = RecordSamples.attachment("img", type = MediaType.PNG)
        data.records.value = listOf(RecordSamples.record(attachments = listOf(pdf, image)))
        data.streams["img"] = syntheticPng()
        val file = File(context.cacheDir, "synthetic.pdf").apply { writeBytes(com.pirlruc.medsilo.data.files.FileFixtures.pdf()) }
        data.pdf = { ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY) }
        show { session() }
        click(RecordsTags.row("r1"))
        click(RecordsTags.attachment("doc"))
        waitFor(RecordsTags.VIEWER_PAGE)
        click(RecordsTags.VIEWER_NEXT)
        waitFor(RecordsTags.VIEWER_PAGE)
        // Below STARTED the screen stops collecting state, so the proof is the closed renderer.
        lifecycle.registry.currentState = Lifecycle.State.CREATED
        compose.waitUntil(5_000) { ShadowPdfRenderer.closed == 1 }
        lifecycle.registry.currentState = Lifecycle.State.RESUMED
        waitFor(RecordsTags.VIEWER_PAGE)
        compose.onNodeWithTag(RecordsTags.VIEWER_PAGE_LABEL).assertTextEquals(context.getString(com.pirlruc.medsilo.R.string.viewer_page, 2, 2))
        click(RecordsTags.BACK)
        click(RecordsTags.attachment("img"))
        waitFor(RecordsTags.VIEWER_IMAGE)
        compose.waitUntil(5_000) { ShadowPdfRenderer.closed == 2 }
    }

    @Test
    fun readLabValuesFromAFileConfirmThemAndEditThemFromTheRecord() {
        val png = RecordSamples.attachment("img", type = MediaType.PNG)
        data.records.value = listOf(RecordSamples.record(details = RecordDetails.LabPanel, attachments = listOf(png)))
        data.streams["img"] = syntheticPng()
        show { session() }
        click(RecordsTags.row("r1"))
        exists(LabTags.RESULTS_EMPTY)
        click(LabTags.read("img"))
        waitFor(LabTags.row(0))
        click(LabTags.CONFIRM)
        waitFor(RecordsTags.DETAIL)
        val save = data.labSaves.single() as LabReviewSave.FromAttachment
        assertEquals("img", save.attachmentId)
        assertEquals(listOf("glucose"), save.rows.map { it.analyteId })
        assertTrue(save.extractedText.orEmpty().contains("Glicose"))
        data.labResults.value = listOf(LabSamples.stored(0, attachmentId = "img"))
        waitFor(LabTags.result(0))
        click(LabTags.EDIT_VALUES)
        waitFor(LabTags.row(0))
        click(LabTags.CANCEL)
        exists(RecordsTags.DETAIL)
        assertEquals(1, data.labSaves.size)
    }

    @Test
    fun aNewSessionStartsOverAndANewRecordCanBeAbandoned() {
        var key: Any by mutableStateOf(Any())
        data.attachResult = AttachResult.Added(RecordSamples.attachment("x"), duplicate = true)
        show { session(key) }
        click(RecordsTags.ADD)
        exists(RecordsTags.FORM)
        click(RecordsTags.BACK)
        exists(RecordsTags.EMPTY)
        click(RecordsTags.ADD)
        key = Any()
        compose.waitForIdle()
        exists(RecordsTags.FORM)
        click(RecordsTags.BACK)
        exists(RecordsTags.LIST)
    }
}
