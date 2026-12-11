package com.pirlruc.medsilo.ui.imports

import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.data.BatchDeleteResult
import com.pirlruc.medsilo.data.ImportResult
import com.pirlruc.medsilo.data.health.HealthAvailability
import com.pirlruc.medsilo.data.health.HealthReadResult
import com.pirlruc.medsilo.domain.reading.GlucoseUnit
import com.pirlruc.medsilo.domain.reading.ReadingIssue
import com.pirlruc.medsilo.domain.reading.ReadingKind
import com.pirlruc.medsilo.domain.reading.ReadingSource
import com.pirlruc.medsilo.domain.reading.ReadingValidator
import com.pirlruc.medsilo.domain.reading.csv.CsvHints
import com.pirlruc.medsilo.domain.reading.csv.CsvNeed
import com.pirlruc.medsilo.domain.reading.csv.CsvParseResult
import com.pirlruc.medsilo.domain.reading.csv.DateOrder
import com.pirlruc.medsilo.domain.reading.csv.ReadingCsvParser
import com.pirlruc.medsilo.domain.reading.csv.SkipReason
import io.kotest.property.Arb
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.checkAll
import java.time.Duration
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImportLogicTest {
    private val now = ImportSamples.NOW
    private val zone = ImportSamples.ZONE

    private fun parsed(name: String, hints: CsvHints = CsvHints()) = ReadingCsvParser.parse(ImportSamples.csv(name), hints) as CsvParseResult.Parsed

    @Test
    fun aLibreViewExportBecomesCheckedDraftsAndAPreview() {
        val prepared = ImportPrep.csv(parsed("libreview-mgdl-dayfirst.csv"), zone, now)
        val summary = prepared.summary
        assertEquals(ReadingSource.CSV_LIBREVIEW, summary.source)
        assertEquals(prepared.drafts.size, summary.count)
        assertTrue(summary.count > 0)
        assertTrue(summary.samples.size <= ImportPrep.SAMPLES)
        assertTrue(summary.reasons.size <= ImportPrep.TOP_REASONS)
        assertEquals(zone.id, summary.zone)
        assertEquals(prepared.drafts.first().measuredAt, summary.from)
        prepared.drafts.forEach { assertEquals(emptySet<ReadingIssue>(), ReadingValidator.checkImported(it, now)) }
    }

    @Test
    fun meterRowsThatCannotBeReadAreCountedByReason() {
        val summary = ImportPrep.csv(parsed("meter-hi-lo.csv"), zone, now).summary
        assertEquals(ReadingSource.CSV_METER, summary.source)
        assertTrue(summary.skipped > 0)
        assertTrue(summary.reasons.any { it.reason == ImportSkip.OUT_OF_METER_RANGE })
        assertEquals(summary.reasons.sortedByDescending { it.count }, summary.reasons)
    }

    @Test
    fun aFileThatNeedsAChoiceSaysSo() {
        val summary = ImportPrep.csv(parsed("meter-no-unit.csv"), zone, now).summary
        assertEquals(setOf(CsvNeed.UNIT), summary.needs)
        assertNull(summary.unit)
        val chosen = ImportPrep.csv(parsed("meter-no-unit.csv", CsvHints(unit = GlucoseUnit.MG_DL)), zone, now).summary
        assertEquals(emptySet<CsvNeed>(), chosen.needs)
        assertEquals(GlucoseUnit.MG_DL, chosen.unit)
        assertTrue(chosen.count > 0)
    }

    @Test
    fun rowsInTheFutureNeverReachTheSave() {
        val early = ImportSamples.NOW.minus(Duration.ofDays(30))
        val prepared = ImportPrep.csv(parsed("libreview-mgdl-dayfirst.csv"), zone, early)
        assertEquals(0, prepared.drafts.size)
        assertEquals(ImportSkip.FUTURE_TIME, prepared.summary.reasons.first().reason)
        assertNull(prepared.summary.from)
    }

    @Test
    fun healthSamplesAreCheckedLikeAnyImport() {
        val prepared = ImportPrep.health(ReadingKind.GLUCOSE, ImportSamples.samples, zone, now)
        assertEquals(listOf("hc-1", "hc-2", "hc-3"), prepared.drafts.map { it.sourceKey })
        assertEquals(4, prepared.summary.skipped)
        assertTrue(prepared.summary.truncated)
        assertEquals(setOf(ImportSkip.NOT_USABLE, ImportSkip.IMPLAUSIBLE, ImportSkip.CHECK_FAILED), prepared.summary.reasons.map { it.reason }.toSet())
        val clean = ImportPrep.health(ReadingKind.WEIGHT, HealthReadResult.Samples(emptyList(), 0, false), zone, now)
        assertTrue(clean.summary.reasons.isEmpty())
    }

    @Test
    fun theHealthWindowStartsWhereItShould() {
        assertEquals(now.minus(Duration.ofDays(7)), ImportPrep.healthFrom(HealthWindow.DAYS_7, now, null))
        assertEquals(now.minus(Duration.ofDays(30)), ImportPrep.healthFrom(HealthWindow.SINCE_LAST, now, null))
        val last = now.minus(Duration.ofDays(3))
        assertEquals(last.minus(Duration.ofDays(1)), ImportPrep.healthFrom(HealthWindow.SINCE_LAST, now, last))
        assertEquals(now.minus(Duration.ofDays(90)), ImportPrep.healthFrom(HealthWindow.SINCE_LAST, now, now.minus(Duration.ofDays(400))))
        assertEquals(now.minus(Duration.ofDays(1)), ImportPrep.healthFrom(HealthWindow.SINCE_LAST, now, now.plus(Duration.ofDays(2))))
    }

    @Test
    fun everySkipReasonAndFailureHasText() {
        assertEquals(SkipReason.entries.size, SkipReason.entries.map(ImportPrep::reasonFor).toSet().size)
        assertEquals(ImportSkip.FUTURE_TIME, ImportPrep.reasonFor(setOf(ReadingIssue.TIME_IN_FUTURE, ReadingIssue.VALUE_IMPLAUSIBLE)))
        assertEquals(ImportSkip.CHECK_FAILED, ImportPrep.reasonFor(setOf(ReadingIssue.UNIT_UNKNOWN)))
        assertEquals(ImportSkip.entries.size, ImportSkip.entries.map(ImportText::skipLabel).toSet().size)
        assertEquals(ImportFailure.entries.size, ImportFailure.entries.map(ImportText::failure).toSet().size)
        assertEquals(HealthWindow.entries.size, HealthWindow.entries.map(ImportText::window).toSet().size)
        val pressure = SampleRow(ImportSamples.NOW, 0, "120", "80", "mmHg", null)
        assertEquals("120/80 mmHg", ImportText.sample(pressure, Locale.ENGLISH))
        assertEquals("5,6 mmol/L", ImportText.sample(pressure.copy(value = "5.6", value2 = null, unit = "mmol/L"), Locale.forLanguageTag("pt-PT")))
        assertEquals(R.string.import_order_day_first, ImportText.order(DateOrder.DAY_FIRST))
        assertEquals(R.string.import_order_month_first, ImportText.order(DateOrder.MONTH_FIRST))
        assertEquals(
            listOf("health_window_days_7", "health_kind_weight", "health_allow_glucose", "health_import_glucose", "health_declined_weight", "import_order_day_first", "import_sample_0"),
            listOf(
                ImportTags.window(HealthWindow.DAYS_7),
                ImportTags.kindRow(ReadingKind.WEIGHT),
                ImportTags.allow(ReadingKind.GLUCOSE),
                ImportTags.start(ReadingKind.GLUCOSE),
                ImportTags.declined(ReadingKind.WEIGHT),
                ImportTags.order(DateOrder.DAY_FIRST),
                ImportTags.sample(0),
            ),
        )
    }

    private val file = ImportUiState(ImportOrigin.FILE)
    private val health = ImportUiState(ImportOrigin.HEALTH_CONNECT)

    private fun reduce(state: ImportUiState, vararg actions: ImportAction) = actions.fold(state, ImportReducer::reduce)

    @Test
    fun aFileIsPickedReadPreviewedSavedAndUndone() {
        assertEquals(file, reduce(file, ImportEvent.Picked(false)))
        assertEquals(health, reduce(health, ImportEvent.Picked(true)))
        val reading = reduce(file, ImportEvent.Picked(true))
        assertEquals(ImportStep.Reading(ReadingKind.GLUCOSE), reading.step)
        assertEquals(reading, reduce(reading, ImportEvent.Confirm))
        val preview = reduce(reading, ImportResultAction.Prepared(ImportSamples.summary()))
        assertTrue((preview.step as ImportStep.Preview).canConfirm)
        val saving = reduce(preview, ImportEvent.Confirm)
        assertEquals(ImportStep.Saving(ImportSamples.summary()), saving.step)
        assertEquals(saving, reduce(saving, ImportEvent.Confirm))
        assertEquals(saving, reduce(saving, ImportEvent.Cancel))
        val done = reduce(saving, ImportResultAction.SaveDone(ImportResult.Saved(10, 2, "b9")))
        assertEquals(ImportStep.Done(10, 5, "b9"), done.step)
        val undoing = reduce(done, ImportEvent.Undo)
        assertEquals(UndoState.RUNNING, (undoing.step as ImportStep.Done).undo)
        assertEquals(undoing, reduce(undoing, ImportEvent.Undo))
        assertEquals(undoing, reduce(undoing, ImportEvent.Cancel))
        val failedUndo = reduce(undoing, ImportResultAction.UndoDone(BatchDeleteResult.Locked))
        assertEquals(UndoState.FAILED, (failedUndo.step as ImportStep.Done).undo)
        val undone = reduce(failedUndo, ImportEvent.Undo, ImportResultAction.UndoDone(BatchDeleteResult.Deleted(10)))
        assertEquals(ImportStep.Done(10, 5, "b9", UndoState.DONE, 10), undone.step)
        assertEquals(undone, reduce(undone, ImportEvent.Undo))
        assertEquals(undone, reduce(undone, ImportResultAction.UndoDone(null)))
        assertEquals(ImportStep.Idle, reduce(undone, ImportEvent.Cancel).step)
        val nothingAdded = reduce(saving, ImportResultAction.SaveDone(ImportResult.Saved(0, 12, null)))
        assertEquals(nothingAdded, reduce(nothingAdded, ImportEvent.Undo))
    }

    @Test
    fun saveFailuresAreNamed() {
        val saving = file.copy(step = ImportStep.Saving(ImportSamples.summary()))
        assertEquals(ImportStep.Failed(ImportFailure.REFUSED), reduce(saving, ImportResultAction.SaveDone(ImportResult.Invalid())).step)
        assertEquals(ImportStep.Failed(ImportFailure.LOCKED), reduce(saving, ImportResultAction.SaveDone(ImportResult.Locked)).step)
        val failed = reduce(saving, ImportResultAction.SaveDone(null))
        assertEquals(ImportStep.Failed(ImportFailure.SAVE_FAILED), failed.step)
        assertEquals(failed, reduce(failed, ImportEvent.Confirm))
        assertEquals(ImportStep.Idle, reduce(failed, ImportEvent.Cancel).step)
    }

    @Test
    fun readsFailOrAreCancelled() {
        val reading = reduce(file, ImportEvent.Picked(true))
        assertEquals(ImportStep.Failed(ImportFailure.TOO_LARGE), reduce(reading, ImportResultAction.ReadFailed(ImportFailure.TOO_LARGE)).step)
        assertEquals(ImportStep.Idle, reduce(reading, ImportEvent.Cancel).step)
        assertEquals(ImportStep.Idle, reduce(reading.copy(step = ImportStep.Preview(ImportSamples.summary())), ImportEvent.Cancel).step)
    }

    @Test
    fun choicesAreCollectedThenTheFileIsReadAgain() {
        val both = file.copy(step = ImportStep.Preview(ImportSamples.summary(needs = setOf(CsvNeed.UNIT, CsvNeed.DATE_ORDER))))
        assertFalse((both.step as ImportStep.Preview).canConfirm)
        assertEquals(both, reduce(both, ImportEvent.Confirm))
        val unit = reduce(both, ImportEvent.ChooseUnit(GlucoseUnit.MMOL_L))
        assertEquals(CsvHints(unit = GlucoseUnit.MMOL_L), (unit.step as ImportStep.Preview).choices)
        assertEquals(ImportStep.Reading(ReadingKind.GLUCOSE, CsvHints(GlucoseUnit.MMOL_L, DateOrder.MONTH_FIRST)), reduce(unit, ImportEvent.ChooseOrder(DateOrder.MONTH_FIRST)).step)
        val orderOnly = file.copy(step = ImportStep.Preview(ImportSamples.summary(needs = setOf(CsvNeed.DATE_ORDER))))
        assertEquals(ImportStep.Reading(ReadingKind.GLUCOSE, CsvHints(dateOrder = DateOrder.DAY_FIRST)), reduce(orderOnly, ImportEvent.ChooseOrder(DateOrder.DAY_FIRST)).step)
        val complete = file.copy(step = ImportStep.Preview(ImportSamples.summary()))
        assertEquals(complete, reduce(complete, ImportEvent.ChooseUnit(GlucoseUnit.MG_DL)))
        val empty = file.copy(step = ImportStep.Preview(ImportSamples.summary(count = 0)))
        assertEquals(empty, reduce(empty, ImportEvent.Confirm))
    }

    @Test
    fun healthPermissionsAndReadsFollowTheAnswers() {
        val checked = reduce(health, ImportResultAction.Checked(HealthAvailability.AVAILABLE, setOf(ReadingKind.WEIGHT)))
        assertEquals(health.copy(health = HealthPanel(HealthAvailability.AVAILABLE, setOf(ReadingKind.WEIGHT))), checked)
        assertEquals(checked, reduce(checked, ImportEvent.Start(ReadingKind.GLUCOSE)))
        val declined = reduce(checked, ImportEvent.PermissionAnswered(ReadingKind.GLUCOSE, false), ImportEvent.PermissionAnswered(ReadingKind.GLUCOSE, false))
        assertEquals(mapOf(ReadingKind.GLUCOSE to 2), declined.health.declined)
        val allowed = reduce(declined, ImportEvent.PermissionAnswered(ReadingKind.GLUCOSE, true))
        assertEquals(setOf(ReadingKind.WEIGHT, ReadingKind.GLUCOSE), allowed.health.granted)
        assertEquals(emptyMap<ReadingKind, Int>(), allowed.health.declined)
        val windowed = reduce(allowed, ImportEvent.SetWindow(HealthWindow.SINCE_LAST), ImportEvent.ShowHow(true))
        assertEquals(HealthWindow.SINCE_LAST, windowed.health.window)
        assertTrue(windowed.health.showHow)
        val reading = reduce(windowed, ImportEvent.Start(ReadingKind.GLUCOSE))
        assertEquals(ImportStep.Reading(ReadingKind.GLUCOSE), reading.step)
        val revoked = reduce(reading, ImportResultAction.ReadFailed(ImportFailure.PERMISSION_MISSING))
        assertEquals(ImportStep.Idle, revoked.step)
        assertEquals(ReadingKind.GLUCOSE, revoked.health.missing)
        assertEquals(setOf(ReadingKind.WEIGHT), revoked.health.granted)
        assertEquals(revoked, reduce(revoked, ImportEvent.Undo))
        val unavailable = reduce(health, ImportResultAction.Checked(HealthAvailability.NOT_SUPPORTED, emptySet()))
        assertEquals(unavailable, reduce(unavailable.copy(health = unavailable.health.copy(granted = setOf(ReadingKind.GLUCOSE))), ImportEvent.Start(ReadingKind.GLUCOSE)).copy(health = unavailable.health))
    }

    private val actions: Arb<ImportAction> = Arb.choice(
        Arb.element(
            ImportEvent.Picked(true), ImportEvent.Confirm, ImportEvent.Undo, ImportEvent.Cancel, ImportEvent.ShowHow(true),
            ImportEvent.ChooseUnit(GlucoseUnit.MG_DL), ImportEvent.ChooseOrder(DateOrder.DAY_FIRST), ImportEvent.SetWindow(HealthWindow.DAYS_7),
            ImportResultAction.Prepared(ImportSamples.summary()), ImportResultAction.ReadFailed(ImportFailure.EMPTY),
            ImportResultAction.SaveDone(ImportResult.Saved(1, 0, "b")), ImportResultAction.UndoDone(BatchDeleteResult.Deleted(1)),
            ImportResultAction.Checked(HealthAvailability.AVAILABLE, setOf(ReadingKind.GLUCOSE)),
        ),
        Arb.element(ReadingKind.entries).map { ImportEvent.Start(it) },
        Arb.element(ReadingKind.entries).map { ImportEvent.PermissionAnswered(it, true) },
    )

    @Test
    fun closedIsTerminal(): Unit = runBlocking {
        checkAll(Arb.list(actions, 0..15)) { sequence ->
            val closed = health.copy(step = ImportStep.Closed)
            assertEquals(closed, sequence.fold(closed, ImportReducer::reduce))
        }
    }
}
