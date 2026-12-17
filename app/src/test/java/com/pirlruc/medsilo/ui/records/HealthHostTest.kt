package com.pirlruc.medsilo.ui.records

import android.app.Activity
import android.app.Application
import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import com.pirlruc.medsilo.data.TrendableAnalyte
import com.pirlruc.medsilo.data.csv.CsvFileResult
import com.pirlruc.medsilo.data.csv.FakeCsvFiles
import com.pirlruc.medsilo.data.files.CaptureFiles
import com.pirlruc.medsilo.data.files.ImportSource
import com.pirlruc.medsilo.data.files.ThumbnailCache
import com.pirlruc.medsilo.data.health.FakeHealthReader
import com.pirlruc.medsilo.data.ocr.FakeRecognizer
import com.pirlruc.medsilo.data.ocr.LabScanner
import com.pirlruc.medsilo.data.ocr.PageRasterizer
import com.pirlruc.medsilo.domain.lab.AnalyteCatalogue
import com.pirlruc.medsilo.domain.reading.GlucoseUnit
import com.pirlruc.medsilo.domain.reading.ReadingKind
import com.pirlruc.medsilo.domain.reading.ReadingSource
import com.pirlruc.medsilo.domain.record.RecordDetails
import com.pirlruc.medsilo.ui.appointments.FakeAppointmentsData
import com.pirlruc.medsilo.ui.imports.ImportSamples
import com.pirlruc.medsilo.ui.imports.ImportTags
import com.pirlruc.medsilo.ui.medication.FakeMedicationData
import com.pirlruc.medsilo.ui.readings.FakeReadingsData
import com.pirlruc.medsilo.ui.readings.ReadingsTags
import com.pirlruc.medsilo.ui.records.lab.LabSamples
import com.pirlruc.medsilo.ui.reminders.FakeReminderAccess
import com.pirlruc.medsilo.ui.theme.MedsiloTheme
import com.pirlruc.medsilo.ui.trends.TrendSamples
import com.pirlruc.medsilo.ui.trends.TrendsTags
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The trend, readings and import routes inside the records host, on fake data, with the picker and permission dialog answered in-process. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], application = Application::class, qualifiers = "w411dp-h1600dp")
class HealthHostTest {
    @get:Rule
    val compose = createComposeRule()

    private val context get() = ApplicationProvider.getApplicationContext<Application>()
    private val data = FakeRecordsData()
    private val readings = FakeReadingsData()
    private val health = FakeHealthReader()
    private val csv = FakeCsvFiles()
    private val medications = FakeMedicationData()
    private val external = mutableListOf<Boolean>()
    private val launched = mutableListOf<String>()
    private var noActivity = false

    private val registry = object : ActivityResultRegistry() {
        override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
            if (noActivity) throw ActivityNotFoundException()
            if (contract is ActivityResultContracts.OpenDocument) {
                launched += (input as Array<*>).joinToString()
                dispatchResult(requestCode, Uri.parse("content://synthetic/readings.csv"))
            } else {
                val intent = contract.createIntent(context, input)
                launched += intent.action.orEmpty()
                dispatchResult(requestCode, contract.parseResult(Activity.RESULT_OK, intent))
            }
        }
    }

    private fun session() = RecordsSession(
        key = data,
        personId = "default",
        data = data,
        importer = { ImportSource(3, null) { byteArrayOf(1, 2, 3).inputStream() } },
        capture = CaptureFiles(context, File(context.cacheDir, "capture")),
        thumbnails = ThumbnailCache(),
        scanner = LabScanner(data, PageRasterizer(data, Dispatchers.IO) { null }, FakeRecognizer(), Semaphore(1)),
        readings = readings,
        health = health,
        csvFiles = csv,
        medications = medications,
        reminderAccess = FakeReminderAccess(),
        appointments = FakeAppointmentsData(),
    )

    private fun show() {
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = registry
        }
        val session = session()
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                MedsiloTheme { RecordsHost(session, "Synthetic", { external += it }) {} }
            }
        }
    }

    private fun waitFor(tag: String) {
        compose.waitUntil(5_000) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun click(tag: String) {
        waitFor(tag)
        compose.onNodeWithTag(tag).performClick()
        compose.waitForIdle()
    }

    @Test
    fun trendsOpenFromTheListAndFromALabRow() {
        val glucose = AnalyteCatalogue.default.byId("glucose")!!
        data.trendable.value = listOf(TrendableAnalyte(glucose, 1, RecordSamples.DAY))
        data.trends.value = mapOf("glucose" to TrendSamples.sameRange)
        data.records.value = listOf(RecordSamples.record(details = RecordDetails.LabPanel))
        data.labResults.value = listOf(LabSamples.stored(0))
        show()
        click(RecordsTags.TRENDS)
        click(TrendsTags.analyte("glucose"))
        waitFor(TrendsTags.CHART)
        click(RecordsTags.BACK)
        click(RecordsTags.BACK)
        click(RecordsTags.row("r1"))
        compose.onNodeWithTag(RecordsTags.DETAIL).performScrollToNode(hasTestTag(TrendsTags.link("glucose")))
        click(TrendsTags.link("glucose"))
        waitFor(TrendsTags.DETAIL)
        click(RecordsTags.BACK)
        waitFor(RecordsTags.DETAIL)
    }

    @Test
    fun aReadingIsAddedByHandAndTheFormCloses() {
        show()
        click(RecordsTags.READINGS)
        click(ReadingsTags.ADD)
        waitFor(ReadingsTags.EDIT_VALUE)
        compose.onNodeWithTag(ReadingsTags.EDIT_VALUE).performTextInput("96")
        click(ReadingsTags.EDIT_SAVE)
        waitFor(ReadingsTags.SCREEN)
        assertEquals("96", readings.manualSaves.single().second.value)
        click(ReadingsTags.kind(ReadingKind.WEIGHT))
        click(RecordsTags.BACK)
        waitFor(RecordsTags.EMPTY)
    }

    @Test
    fun aCsvFileIsPickedPreviewedAndImported() {
        csv.result = CsvFileResult.Text(File("../fixtures/synthetic/readings/meter-no-unit.csv").readText())
        show()
        click(RecordsTags.READINGS)
        click(ReadingsTags.IMPORT_FILE)
        click(ImportTags.PICK)
        assertEquals(listOf("text/csv, text/comma-separated-values, text/plain, application/vnd.ms-excel"), launched)
        assertEquals(listOf(true, false), external)
        waitFor(ImportTags.NEEDS)
        click(ReadingsTags.unit(GlucoseUnit.MG_DL))
        waitFor(ImportTags.COUNT)
        click(ImportTags.CONFIRM)
        waitFor(ImportTags.DONE)
        assertEquals(ReadingSource.CSV_METER, readings.imports.single().source)
        click(ImportTags.FINISH)
        waitFor(ReadingsTags.SCREEN)
    }

    @Test
    fun healthConnectAsksForOnePermissionPerTapThenImports() {
        health.result = { ImportSamples.samples.copy(drafts = emptyList()) }
        show()
        click(RecordsTags.READINGS)
        click(ReadingsTags.IMPORT_HEALTH)
        health.granted = setOf(ReadingKind.WEIGHT)
        click(ImportTags.allow(ReadingKind.WEIGHT))
        click(ImportTags.allow(ReadingKind.GLUCOSE))
        assertEquals(listOf(setOf("fake.permission.WEIGHT"), setOf("fake.permission.GLUCOSE")), health.launches)
        assertTrue(health.launches.all { it.size == 1 })
        click(ImportTags.start(ReadingKind.WEIGHT))
        waitFor(ImportTags.PREVIEW)
        click(ImportTags.CANCEL)
        click(ImportTags.HOW)
        waitFor(ImportTags.HOW_PANEL)
        click(ImportTags.HOW_CLOSE)
        waitFor(ImportTags.HEALTH)
    }

    @Test
    fun noPickerOrPermissionActivityLeavesTheImportWhereItWas() {
        show()
        click(RecordsTags.READINGS)
        click(ReadingsTags.IMPORT_FILE)
        noActivity = true
        click(ImportTags.PICK)
        waitFor(ImportTags.PICK)
        click(RecordsTags.BACK)
        click(ReadingsTags.IMPORT_HEALTH)
        click(ImportTags.allow(ReadingKind.GLUCOSE))
        waitFor(ImportTags.allow(ReadingKind.GLUCOSE))
        assertEquals(listOf(true, false, true, false), external)
        assertTrue(health.launches.isEmpty())
    }
}
