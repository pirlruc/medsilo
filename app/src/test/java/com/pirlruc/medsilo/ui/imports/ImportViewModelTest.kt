package com.pirlruc.medsilo.ui.imports

import android.app.Application
import android.net.Uri
import androidx.lifecycle.ViewModelStore
import com.pirlruc.medsilo.data.ImportResult
import com.pirlruc.medsilo.data.csv.CsvFileReader
import com.pirlruc.medsilo.data.csv.CsvFileResult
import com.pirlruc.medsilo.data.csv.FakeCsvFiles
import com.pirlruc.medsilo.data.health.FakeHealthReader
import com.pirlruc.medsilo.data.health.HealthAvailability
import com.pirlruc.medsilo.data.health.HealthReadResult
import com.pirlruc.medsilo.domain.reading.GlucoseUnit
import com.pirlruc.medsilo.domain.reading.ReadingIssue
import com.pirlruc.medsilo.domain.reading.ReadingKind
import com.pirlruc.medsilo.domain.reading.ReadingSource
import com.pirlruc.medsilo.domain.reading.ReadingValidator
import com.pirlruc.medsilo.domain.reading.csv.CsvNeed
import com.pirlruc.medsilo.domain.reading.csv.DateOrder
import com.pirlruc.medsilo.ui.readings.FakeReadingsData
import com.pirlruc.medsilo.ui.records.createdIn
import io.kotest.property.Arb
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.constant
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.checkAll
import java.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A file read the test finishes by hand, to lock the vault while it runs. */
private class HeldFile : CsvFileReader {
    val result = CompletableDeferred<CsvFileResult>()
    var calls = 0

    override suspend fun read(uri: Uri, maxBytes: Int): CsvFileResult {
        calls += 1
        return result.await()
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class ImportViewModelTest {
    private val main = UnconfinedTestDispatcher()
    private val data = FakeReadingsData()
    private val files = FakeCsvFiles()
    private val health = FakeHealthReader(granted = setOf(ReadingKind.GLUCOSE)) { ImportSamples.samples }
    private val stores = mutableListOf<ViewModelStore>()
    private val uri = Uri.parse("content://synthetic/readings.csv")

    @Before
    fun setUp() {
        Dispatchers.setMain(main)
    }

    @After
    fun tearDown() {
        stores.forEach { it.clear() }
        Dispatchers.resetMain()
    }

    private fun model(origin: ImportOrigin = ImportOrigin.FILE, csv: CsvFileReader = files, readings: FakeReadingsData = data) = createdIn(ViewModelStore().also { stores += it }) {
        ImportViewModel(origin, readings, csv, health, ImportDispatchers(main, main), { ImportSamples.NOW }, { ImportSamples.ZONE })
    }

    private fun ImportViewModel.step() = state.value.step

    private fun fixture(name: String) {
        files.result = CsvFileResult.Text(ImportSamples.csv(name))
    }

    @Test
    fun aFileIsPreviewedThenSavedOnceAndTheHolderIsEmptied() {
        fixture("libreview-mgdl-dayfirst.csv")
        val model = model()
        model.onPicked(null)
        assertEquals(ImportStep.Idle, model.step())
        model.onPicked(uri)
        val preview = model.step() as ImportStep.Preview
        assertTrue(model.holdsPayload)
        assertEquals(listOf(CsvFileReader.DEFAULT_MAX_BYTES), files.reads)
        data.gate = CompletableDeferred()
        model.onEvent(ImportEvent.Confirm)
        model.onEvent(ImportEvent.Confirm)
        assertFalse(model.holdsPayload)
        data.gate!!.complete(Unit)
        assertEquals(1, data.imports.size)
        val request = data.imports.single()
        assertEquals(ReadingSource.CSV_LIBREVIEW, request.source)
        assertEquals(preview.summary.count, request.drafts.size)
        assertEquals(ImportStep.Done(preview.summary.count, preview.summary.skipped, "batch-1"), model.step())
    }

    @Test
    fun invalidRowsAreSkippedAndNeverReachTheSave() {
        fixture("hostile-quotes.csv")
        val model = model()
        model.onPicked(uri)
        val summary = (model.step() as ImportStep.Preview).summary
        assertTrue(summary.skipped > 0)
        model.onEvent(ImportEvent.Confirm)
        data.imports.flatMap { it.drafts }.forEach { assertEquals(emptySet<ReadingIssue>(), ReadingValidator.checkImported(it, ImportSamples.NOW)) }
    }

    @Test
    fun aFileWithoutAUnitIsReadAgainWithTheChoice() {
        fixture("meter-no-unit.csv")
        val model = model()
        model.onPicked(uri)
        assertEquals(setOf(CsvNeed.UNIT), (model.step() as ImportStep.Preview).summary.needs)
        model.onEvent(ImportEvent.Confirm)
        assertTrue(data.imports.isEmpty())
        model.onEvent(ImportEvent.ChooseUnit(GlucoseUnit.MG_DL))
        val chosen = (model.step() as ImportStep.Preview).summary
        assertEquals(GlucoseUnit.MG_DL, chosen.unit)
        assertEquals(emptySet<CsvNeed>(), chosen.needs)
        assertEquals(1, files.reads.size)
        model.onEvent(ImportEvent.Confirm)
        assertEquals(chosen.count, data.imports.single().drafts.size)
    }

    @Test
    fun anAmbiguousDateOrderIsAsked() {
        fixture("meter-ambiguous-date.csv")
        val model = model()
        model.onPicked(uri)
        assertEquals(setOf(CsvNeed.DATE_ORDER), (model.step() as ImportStep.Preview).summary.needs)
        model.onEvent(ImportEvent.ChooseOrder(DateOrder.MONTH_FIRST))
        assertEquals(DateOrder.MONTH_FIRST, (model.step() as ImportStep.Preview).summary.dateOrder)
    }

    @Test
    fun unreadableFilesFailWithAReason() {
        val cases = listOf(
            CsvFileResult.TooLarge to ImportFailure.TOO_LARGE,
            CsvFileResult.Unreadable to ImportFailure.UNREADABLE,
            CsvFileResult.Text("") to ImportFailure.EMPTY,
            CsvFileResult.Text("a,b\n1,2\n") to ImportFailure.NOT_RECOGNISED,
            CsvFileResult.Text("x".repeat(10)) to ImportFailure.NOT_RECOGNISED,
        )
        cases.forEach { (result, failure) ->
            files.result = result
            val model = model()
            model.onPicked(uri)
            assertEquals(ImportStep.Failed(failure), model.step())
            assertFalse(model.holdsPayload)
            model.onEvent(ImportEvent.Cancel)
            assertEquals(ImportStep.Idle, model.step())
        }
    }

    @Test
    fun cancelDropsTheHeldRows() {
        fixture("libreview-mgdl-dayfirst.csv")
        val model = model()
        model.onPicked(uri)
        assertTrue(model.holdsPayload)
        model.onEvent(ImportEvent.Cancel)
        assertFalse(model.holdsPayload)
        assertEquals(ImportStep.Idle, model.step())
    }

    @Test
    fun saveFailuresAreShownAndNothingIsHeld() {
        val outcomes = listOf(
            FakeReadingsData().apply { importResult = ImportResult.Locked } to ImportFailure.LOCKED,
            FakeReadingsData().apply { importResult = ImportResult.Invalid(batch = setOf(ReadingIssue.TOO_MANY_ROWS)) } to ImportFailure.REFUSED,
            FakeReadingsData().apply { failSave = IllegalStateException("closed") } to ImportFailure.SAVE_FAILED,
        )
        outcomes.forEach { (readings, failure) ->
            fixture("libreview-mgdl-dayfirst.csv")
            val model = model(readings = readings)
            model.onPicked(uri)
            model.onEvent(ImportEvent.Confirm)
            assertEquals(ImportStep.Failed(failure), model.step())
            assertFalse(model.holdsPayload)
        }
    }

    @Test
    fun undoRemovesTheBatch() {
        fixture("libreview-mgdl-dayfirst.csv")
        val model = model()
        model.onPicked(uri)
        model.onEvent(ImportEvent.Confirm)
        model.onEvent(ImportEvent.Undo)
        assertEquals(listOf("batch-1"), data.deletedBatches)
        assertEquals(UndoState.DONE, (model.step() as ImportStep.Done).undo)
    }

    @Test
    fun aLockDuringAReadClosesTheImportAndSavesNothing() {
        val held = HeldFile()
        val model = model(csv = held)
        model.onPicked(uri)
        assertEquals(ImportStep.Reading(ReadingKind.GLUCOSE), model.step())
        data.closeVault()
        assertEquals(ImportStep.Closed, model.step())
        held.result.complete(CsvFileResult.Text(ImportSamples.csv("libreview-mgdl-dayfirst.csv")))
        assertEquals(ImportStep.Closed, model.step())
        assertFalse(model.holdsPayload)
        model.onEvent(ImportEvent.Confirm)
        model.onPicked(uri)
        assertTrue(data.imports.isEmpty())
        assertEquals(1, held.calls)
    }

    @Test
    fun aLockDuringThePreviewWipesTheHeldRows() {
        fixture("libreview-mgdl-dayfirst.csv")
        val model = model()
        model.onPicked(uri)
        data.closeVault()
        assertEquals(ImportStep.Closed, model.step())
        assertFalse(model.holdsPayload)
        model.onEvent(ImportEvent.Confirm)
        assertTrue(data.imports.isEmpty())
    }

    @Test
    fun aLateSaveResultAfterALockIsIgnored() {
        fixture("libreview-mgdl-dayfirst.csv")
        val model = model()
        model.onPicked(uri)
        data.gate = CompletableDeferred()
        model.onEvent(ImportEvent.Confirm)
        data.closeVault()
        data.gate!!.complete(Unit)
        assertEquals(ImportStep.Closed, model.step())
        assertTrue(data.imports.isEmpty())
    }

    @Test
    fun clearingTheStoreDisposesTheWatcherAndEmptiesTheHolder() {
        fixture("libreview-mgdl-dayfirst.csv")
        val model = model()
        model.onPicked(uri)
        assertEquals(1, data.watchers)
        stores.single().clear()
        assertEquals(0, data.watchers)
        assertFalse(model.holdsPayload)
    }

    @Test
    fun healthConnectAsksForExactlyOnePermissionPerKind() {
        val model = model(ImportOrigin.HEALTH_CONNECT)
        ReadingKind.entries.forEach { kind -> assertEquals(setOf(health.permissionFor(kind)), model.permissionsFor(kind)) }
        assertEquals(HealthPanel(HealthAvailability.AVAILABLE, setOf(ReadingKind.GLUCOSE)), model.state.value.health)
        model.onPermission(ReadingKind.WEIGHT, setOf(health.permissionFor(ReadingKind.WEIGHT)))
        model.onPermission(ReadingKind.BLOOD_PRESSURE, emptySet())
        assertEquals(setOf(ReadingKind.GLUCOSE, ReadingKind.WEIGHT), model.state.value.health.granted)
        assertEquals(mapOf(ReadingKind.BLOOD_PRESSURE to 1), model.state.value.health.declined)
    }

    @Test
    fun healthSamplesArePreviewedAndSaved() {
        val model = model(ImportOrigin.HEALTH_CONNECT)
        model.onEvent(ImportEvent.SetWindow(HealthWindow.DAYS_7))
        model.onEvent(ImportEvent.Start(ReadingKind.GLUCOSE))
        val summary = (model.step() as ImportStep.Preview).summary
        assertEquals(3, summary.count)
        assertEquals(ImportSamples.NOW.minus(Duration.ofDays(7)), health.reads.single().from)
        assertEquals(ImportPrep.HEALTH_LIMIT, health.reads.single().limit)
        model.onEvent(ImportEvent.Confirm)
        assertEquals(ReadingSource.HEALTH_CONNECT, data.imports.single().source)
        assertEquals(listOf("hc-1", "hc-2", "hc-3"), data.imports.single().drafts.map { it.sourceKey })
    }

    @Test
    fun sinceLastStartsADayBeforeTheNewestImport() {
        data.lastMeasured = ImportSamples.NOW.minus(Duration.ofDays(5))
        val model = model(ImportOrigin.HEALTH_CONNECT)
        model.onEvent(ImportEvent.SetWindow(HealthWindow.SINCE_LAST))
        model.onEvent(ImportEvent.Start(ReadingKind.GLUCOSE))
        assertEquals(ImportSamples.NOW.minus(Duration.ofDays(6)), health.reads.single().from)
    }

    @Test
    fun healthReadFailuresAreNamed() {
        val cases = listOf(
            HealthReadResult.Unavailable to ImportStep.Failed(ImportFailure.UNAVAILABLE),
            HealthReadResult.Failed("SYNTHETIC") to ImportStep.Failed(ImportFailure.HEALTH_FAILED),
            HealthReadResult.PermissionMissing to ImportStep.Idle,
        )
        cases.forEach { (result, step) ->
            health.result = { result }
            val model = model(ImportOrigin.HEALTH_CONNECT)
            model.onEvent(ImportEvent.Start(ReadingKind.GLUCOSE))
            assertEquals(step, model.step())
        }
    }

    @Test
    fun anUnsupportedDeviceIsNeverRead() {
        health.availability = HealthAvailability.NOT_SUPPORTED
        val model = model(ImportOrigin.HEALTH_CONNECT)
        assertEquals(HealthPanel(HealthAvailability.NOT_SUPPORTED), model.state.value.health)
        model.onEvent(ImportEvent.Start(ReadingKind.GLUCOSE))
        assertEquals(ImportStep.Idle, model.step())
        assertTrue(health.reads.isEmpty())
    }

    private sealed interface Step {
        data class Send(val event: ImportEvent) : Step

        data object Pick : Step

        data object Lock : Step
    }

    private val steps: Arb<Step> = Arb.choice(
        Arb.constant(Step.Lock),
        Arb.constant(Step.Pick),
        Arb.element(
            ImportEvent.Confirm,
            ImportEvent.Cancel,
            ImportEvent.Undo,
            ImportEvent.ChooseUnit(GlucoseUnit.MG_DL),
            ImportEvent.ChooseOrder(DateOrder.DAY_FIRST),
            ImportEvent.SetWindow(HealthWindow.DAYS_30),
            ImportEvent.ShowHow(true),
        ).map { Step.Send(it) },
        Arb.element(ReadingKind.entries).map { Step.Send(ImportEvent.Start(it)) },
    )

    @Test
    fun randomSequencesKeepClosedTerminalAndSaveAtMostOnceValidRows() {
        runBlocking {
            checkAll(150, Arb.list(steps, 0..20), Arb.element(ImportOrigin.entries), Arb.element("meter-no-unit.csv", "libreview-mgdl-dayfirst.csv", "meter-hi-lo.csv")) { sequence, origin, name ->
                val readings = FakeReadingsData()
                val csv = FakeCsvFiles(CsvFileResult.Text(ImportSamples.csv(name)))
                val model = ImportViewModel(origin, readings, csv, health, ImportDispatchers(main, main), { ImportSamples.NOW }, { ImportSamples.ZONE })
                var locked = false
                var savesAtLock = 0
                sequence.forEach { step ->
                    when (step) {
                        Step.Lock -> {
                            if (!locked) savesAtLock = readings.imports.size
                            locked = true
                            readings.closeVault()
                        }
                        Step.Pick -> model.onPicked(uri)
                        is Step.Send -> model.onEvent(step.event)
                    }
                    if (locked) {
                        assertEquals(ImportStep.Closed, model.state.value.step)
                        assertFalse(model.holdsPayload)
                        assertEquals(savesAtLock, readings.imports.size)
                    }
                }
                assertTrue(readings.imports.size <= sequence.count { it == Step.Send(ImportEvent.Confirm) })
                readings.imports.flatMap { it.drafts }.forEach { assertTrue(ReadingValidator.checkImported(it, ImportSamples.NOW).isEmpty()) }
            }
        }
    }
}
