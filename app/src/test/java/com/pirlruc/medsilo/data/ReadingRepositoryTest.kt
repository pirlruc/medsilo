package com.pirlruc.medsilo.data

import android.app.Application
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import com.pirlruc.medsilo.data.local.MedsiloDatabase
import com.pirlruc.medsilo.data.local.ReadingEntity
import com.pirlruc.medsilo.domain.reading.GlucoseContext
import com.pirlruc.medsilo.domain.reading.GlucoseRange
import com.pirlruc.medsilo.domain.reading.GlucoseUnit
import com.pirlruc.medsilo.domain.reading.ReadingDraft
import com.pirlruc.medsilo.domain.reading.ReadingIssue
import com.pirlruc.medsilo.domain.reading.ReadingKind
import com.pirlruc.medsilo.domain.reading.ReadingSource
import com.pirlruc.medsilo.domain.reading.ReadingValidator
import com.pirlruc.medsilo.runIgnoringFailure
import com.pirlruc.medsilo.ui.readings.RepositoryReadings
import java.math.BigDecimal
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class ReadingRepositoryTest {
    private val context: Application = ApplicationProvider.getApplicationContext()
    private val opened = mutableListOf<MedsiloDatabase>()
    private val jobs = mutableListOf<CompletableJob>()
    private lateinit var database: MedsiloDatabase
    private lateinit var repo: ReadingRepository
    private var clock = Instant.parse("2026-12-11T12:00:00Z")
    private var next = 0
    private var onNewId: () -> Unit = {}
    private val base = Instant.parse("2026-12-01T08:00:00Z")

    private fun newJob(): CompletableJob = SupervisorJob().also { jobs += it }

    private fun repository(db: MedsiloDatabase, job: CompletableJob): ReadingRepository = ReadingRepository(
        db,
        Vault(CoroutineScope(job + Dispatchers.IO)),
        now = { clock },
        newId = {
            onNewId()
            "id-${next++}"
        },
    )

    private fun memory(): MedsiloDatabase = Room.inMemoryDatabaseBuilder(context, MedsiloDatabase::class.java).allowMainThreadQueries().build().also { opened += it }

    private fun file(name: String, callback: RoomDatabase.QueryCallback? = null): MedsiloDatabase {
        val builder = Room.databaseBuilder(context, MedsiloDatabase::class.java, name).allowMainThreadQueries()
        callback?.let { builder.setQueryCallback(it) { command -> command.run() } }
        return builder.build().also { opened += it }
    }

    private lateinit var job: CompletableJob

    @Before
    fun open() {
        database = memory()
        job = newJob()
        repo = repository(database, job)
    }

    @After
    fun close() {
        jobs.forEach { it.cancel() }
        opened.forEach { runIgnoringFailure { it.close() } }
    }

    private fun glucose(key: String?, minutes: Long = 0, value: String = "100", unit: String = "mg/dL", offset: Int = 0) = ReadingDraft(
        ReadingKind.GLUCOSE,
        base.plusSeconds(minutes * 60),
        offset,
        value,
        null,
        unit,
        GlucoseContext.FASTING,
        key,
    )

    private fun pressure(minutes: Long = 0) = ReadingDraft(ReadingKind.BLOOD_PRESSURE, base.plusSeconds(minutes * 60), 0, "120", "80", "mmHg", null, null)

    private fun import(source: ReadingSource, vararg keys: String) = ReadingImport(source, keys.mapIndexed { index, key -> glucose(key, index.toLong()) })

    private fun window(kind: ReadingKind = ReadingKind.GLUCOSE, from: Long = 0, to: Long = Long.MAX_VALUE, db: MedsiloDatabase = database) = runBlocking { ReadingRepository(db, Vault(CoroutineScope(job + Dispatchers.IO))).observeWindow(kind, from, to).first() }

    private fun count(db: MedsiloDatabase = database): Int = runBlocking {
        db.openHelper.writableDatabase.query("SELECT COUNT(*) FROM reading").use {
            it.moveToFirst()
            it.getInt(0)
        }
    }

    private fun saved(result: ImportResult) = result as ImportResult.Saved

    // Manual rows

    @Test
    fun aManualReadingIsCreatedEditedAndDeleted() = runBlocking {
        val id = (repo.saveManual(null, glucose(null, value = "5,5", unit = "mmol/L")) as ReadingSaveResult.Saved).id
        val stored = window().readings.single()
        assertEquals(id, stored.id)
        assertEquals(BigDecimal("5.5"), stored.value)
        assertEquals(ReadingSource.MANUAL, stored.source)
        assertNull(stored.batchId)
        assertEquals(ReadingSaveResult.Saved(id), repo.saveManual(id, glucose(null, minutes = 5, value = "6.1", unit = "mmol/L")))
        val edited = window().readings.single()
        assertEquals(BigDecimal("6.1"), edited.value)
        assertEquals(base.plusSeconds(300), edited.measuredAt)
        assertEquals(DeleteResult.Deleted, repo.delete(id))
        assertEquals(DeleteResult.NotFound, repo.delete(id))
        assertTrue(window().readings.isEmpty())
    }

    @Test
    fun aManualKeyIsStoredAsManualIdAndReadsBackAsNull() = runBlocking {
        val id = (repo.saveManual(null, glucose("ignored")) as ReadingSaveResult.Saved).id
        val key = database.openHelper.writableDatabase.query("SELECT source_key FROM reading").use {
            it.moveToFirst()
            it.getString(0)
        }
        assertEquals("manual:$id", key)
        assertNull(window().readings.single().sourceKey)
    }

    @Test
    fun oneReadingIsObservedByIdUntilItIsDeleted() = runBlocking {
        val id = (repo.saveManual(null, glucose(null, value = "101")) as ReadingSaveResult.Saved).id
        assertEquals(BigDecimal("101"), RepositoryReadings(repo).observeReading(id).first()?.value)
        repo.delete(id)
        assertNull(repo.observeReading(id).first())
        assertNull(repo.observeReading("missing").first())
    }

    @Test
    fun twoIdenticalManualReadingsAreBothKept() = runBlocking {
        repo.saveManual(null, glucose(null))
        repo.saveManual(null, glucose(null))
        assertEquals(2, window().readings.size)
    }

    @Test
    fun anInvalidManualReadingWritesNothing() = runBlocking {
        val result = repo.saveManual(null, glucose(null, value = "abc"))
        assertEquals(ReadingSaveResult.Invalid(setOf(ReadingIssue.VALUE_INVALID)), result)
        val future = glucose(null).copy(measuredAt = clock.plusSeconds(3_600))
        assertEquals(ReadingSaveResult.Invalid(setOf(ReadingIssue.TIME_IN_FUTURE)), repo.saveManual(null, future))
        assertEquals(0, count())
    }

    @Test
    fun editingAnImportedOrMissingOrOtherKindReadingIsNotFound() = runBlocking {
        saved(repo.saveImport(import(ReadingSource.CSV_METER, "a")))
        val importedId = window().readings.single().id
        assertEquals(ReadingSaveResult.NotFound, repo.saveManual(importedId, glucose(null, value = "200")))
        assertEquals(ReadingSaveResult.NotFound, repo.saveManual("missing", glucose(null)))
        val manual = (repo.saveManual(null, glucose(null)) as ReadingSaveResult.Saved).id
        val asPressure = pressure()
        assertEquals(ReadingSaveResult.NotFound, repo.saveManual(manual, asPressure))
        assertEquals(BigDecimal("100"), window().readings.first { it.id == importedId }.value)
        assertEquals(BigDecimal("100"), window().readings.first { it.id == manual }.value)
    }

    @Test
    fun aBloodPressureReadingKeepsBothValues() = runBlocking {
        repo.saveManual(null, pressure())
        val stored = window(ReadingKind.BLOOD_PRESSURE).readings.single()
        assertEquals(BigDecimal("120"), stored.value)
        assertEquals(BigDecimal("80"), stored.value2)
    }

    // Windows

    @Test
    fun aWindowIsHalfOpenOrderedByInstantAndOfOneKind() = runBlocking {
        val late = glucose("c", minutes = 2, offset = -28_800)
        val early = glucose("a", minutes = 0, offset = 28_800)
        val middle = glucose("b", minutes = 1)
        saved(repo.saveImport(ReadingImport(ReadingSource.CSV_METER, listOf(late, early, middle))))
        repo.saveManual(null, pressure(minutes = 1))
        val from = early.measuredAt.toEpochMilli()
        val to = late.measuredAt.toEpochMilli()
        assertEquals(listOf("a", "b"), window(from = from, to = to).readings.map { it.sourceKey })
        assertEquals(listOf("a", "b", "c"), window(from = from, to = to + 1).readings.map { it.sourceKey })
        assertEquals(1, window(ReadingKind.BLOOD_PRESSURE).readings.size)
        assertTrue(window(from = to + 1).readings.isEmpty())
    }

    @Test
    fun aWindowOverTheCapIsCutAndSaysSo() = runBlocking {
        fun rows(range: IntRange) = range.map { ReadingEntity("r$it", "GLUCOSE", it.toLong(), 0, "100", null, "mg/dL", null, "CSV_METER", "k$it", null, 1) }
        database.withTransaction { rows(1..MAX_WINDOW_ROWS).chunked(1_000).forEach { database.readingDao().insertIgnore(it) } }
        val exact = window()
        assertEquals(MAX_WINDOW_ROWS, exact.readings.size)
        assertFalse(exact.truncated)
        database.readingDao().insert(rows(MAX_WINDOW_ROWS + 1..MAX_WINDOW_ROWS + 1).single())
        val cut = window()
        assertEquals(MAX_WINDOW_ROWS, cut.readings.size)
        assertTrue(cut.truncated)
        assertEquals(1L, cut.readings.first().measuredAt.toEpochMilli())
    }

    @Test
    fun aRowThatNoLongerParsesIsLeftOut() = runBlocking {
        saved(repo.saveImport(import(ReadingSource.CSV_METER, "good")))
        database.readingDao().insert(ReadingEntity("bad", "GLUCOSE", 5, 0, "abc", null, "mg/dL", null, "CSV_METER", "bad", null, 1))
        assertEquals(listOf("good"), window().readings.map { it.sourceKey })
    }

    @Test
    fun theLastMeasuredTimeIsPerKindAndSource() = runBlocking {
        assertNull(repo.lastMeasuredAt(ReadingKind.GLUCOSE, ReadingSource.CSV_METER))
        saved(repo.saveImport(import(ReadingSource.CSV_METER, "a", "b")))
        assertEquals(base.plusSeconds(60), repo.lastMeasuredAt(ReadingKind.GLUCOSE, ReadingSource.CSV_METER))
        assertNull(repo.lastMeasuredAt(ReadingKind.GLUCOSE, ReadingSource.HEALTH_CONNECT))
        assertNull(repo.lastMeasuredAt(ReadingKind.WEIGHT, ReadingSource.CSV_METER))
    }

    // Imports

    @Test
    fun newRowsAreAddedDuplicatesAreSkippedAndRepeatingAddsNothing() = runBlocking {
        val first = saved(repo.saveImport(import(ReadingSource.CSV_METER, "a", "b", "c")))
        assertEquals(3, first.inserted)
        assertEquals(0, first.duplicates)
        assertNotNull(first.batchId)
        assertEquals(ImportResult.Saved(0, 3, null), repo.saveImport(import(ReadingSource.CSV_METER, "a", "b", "c")))
        val mixed = saved(repo.saveImport(import(ReadingSource.CSV_METER, "b", "d")))
        assertEquals(1, mixed.inserted)
        assertEquals(1, mixed.duplicates)
        assertEquals(4, count())
        assertEquals(ImportResult.Saved(0, 0, null), repo.saveImport(ReadingImport(ReadingSource.CSV_METER, emptyList())))
    }

    @Test
    fun theSameKeyInAnotherSourceOrKindIsAnotherReading() = runBlocking {
        saved(repo.saveImport(import(ReadingSource.CSV_METER, "a")))
        assertEquals(1, saved(repo.saveImport(import(ReadingSource.CSV_LIBREVIEW, "a"))).inserted)
        val weight = ReadingDraft(ReadingKind.WEIGHT, base, 0, "70", null, "kg", null, "a")
        assertEquals(1, saved(repo.saveImport(ReadingImport(ReadingSource.CSV_METER, listOf(weight)))).inserted)
        assertEquals(3, count())
    }

    @Test
    fun duplicatesInsideOneFileCountAsDuplicates() = runBlocking {
        val result = saved(repo.saveImport(import(ReadingSource.CSV_METER, "a", "a", "b", "a")))
        assertEquals(2, result.inserted)
        assertEquals(2, result.duplicates)
        assertEquals(2, count())
    }

    @Test
    fun twoThousandFiveHundredRowsGoInThreeChunks() = runBlocking {
        val keys = Array(2_500) { "k$it" }
        val result = saved(repo.saveImport(import(ReadingSource.CSV_METER, *keys)))
        assertEquals(2_500, result.inserted)
        assertEquals(0, result.duplicates)
        assertEquals(2_500, count())
        assertEquals(
            1,
            database.openHelper.writableDatabase.query("SELECT COUNT(DISTINCT batch_id) FROM reading").use {
                it.moveToFirst()
                it.getInt(0)
            },
        )
    }

    @Test
    fun oneInvalidRowWritesNothingAndNamesTheRow() = runBlocking {
        val drafts = listOf(glucose("a"), glucose("b", value = "abc"), glucose("c", unit = "stone"))
        val result = repo.saveImport(ReadingImport(ReadingSource.CSV_METER, drafts))
        assertEquals(
            ImportResult.Invalid(rows = mapOf(1 to setOf(ReadingIssue.VALUE_INVALID), 2 to setOf(ReadingIssue.UNIT_UNKNOWN))),
            result,
        )
        assertEquals(0, count())
    }

    @Test
    fun aBlankMissingOrTooLongKeyIsRefusedAndNothingIsWritten() = runBlocking {
        listOf(null, "", "  ", "x".repeat(ReadingValidator.MAX_SOURCE_KEY + 1)).forEach { key ->
            val result = repo.saveImport(ReadingImport(ReadingSource.CSV_METER, listOf(glucose("ok"), glucose(key))))
            assertEquals(ImportResult.Invalid(rows = mapOf(1 to setOf(ReadingIssue.SOURCE_KEY_INVALID))), result)
        }
        assertEquals(0, count())
        assertEquals(1, saved(repo.saveImport(ReadingImport(ReadingSource.CSV_METER, listOf(glucose("x".repeat(ReadingValidator.MAX_SOURCE_KEY)))))).inserted)
    }

    @Test
    fun theRowCapIsExactAndOneMoreIsRefused() = runBlocking {
        val drafts = List(ReadingValidator.MAX_IMPORT_ROWS) { glucose("k$it", minutes = (it % 1_000).toLong()) }
        assertEquals(
            ImportResult.Invalid(batch = setOf(ReadingIssue.TOO_MANY_ROWS)),
            repo.saveImport(ReadingImport(ReadingSource.CSV_METER, drafts + glucose("one-more"))),
        )
        assertEquals(0, count())
        val result = saved(repo.saveImport(ReadingImport(ReadingSource.CSV_METER, drafts)))
        assertEquals(ReadingValidator.MAX_IMPORT_ROWS, result.inserted)
    }

    @Test
    fun anImportOfManualRowsIsNotAllowed() {
        assertThrows(IllegalArgumentException::class.java) { ReadingImport(ReadingSource.MANUAL, emptyList()) }
    }

    @Test
    fun aSubmittedImportThatIsSubmittedAgainIsANoOp() = runBlocking {
        val request = import(ReadingSource.HEALTH_CONNECT, "hc:1", "hc:2")
        val first = saved(repo.saveImport(request))
        val second = saved(repo.saveImport(request))
        assertEquals(2, first.inserted)
        assertEquals(0, second.inserted)
        assertEquals(2, second.duplicates)
        assertEquals(2, count())
    }

    // Undo

    @Test
    fun undoingABatchDeletesOnlyTheRowsThatImportAdded() = runBlocking {
        val first = saved(repo.saveImport(import(ReadingSource.CSV_METER, "a", "b", "c")))
        clock = clock.plusSeconds(60)
        val second = saved(repo.saveImport(import(ReadingSource.CSV_METER, "b", "c", "d", "e")))
        repo.saveManual(null, glucose(null))
        assertEquals(listOf(second.batchId, first.batchId), repo.observeRecentImports().first().map { it.batchId })
        assertEquals(listOf(2, 3), repo.observeRecentImports().first().map { it.rows })
        assertEquals(BatchDeleteResult.Deleted(2), repo.deleteBatch(checkNotNull(second.batchId)))
        assertEquals(listOf("a", "b", "c"), window().readings.mapNotNull { it.sourceKey })
        assertEquals(listOf(first.batchId), repo.observeRecentImports().first().map { it.batchId })
        assertEquals(1, window().readings.count { it.source == ReadingSource.MANUAL })
        assertEquals(BatchDeleteResult.Deleted(0), repo.deleteBatch(checkNotNull(second.batchId)))
        // Undone, the same rows can be imported again.
        assertEquals(2, saved(repo.saveImport(import(ReadingSource.CSV_METER, "d", "e"))).inserted)
    }

    @Test
    fun recentImportsListTheBatchSourceKindRangeAndAreCapped() = runBlocking {
        repeat(22) { n ->
            clock = clock.plusSeconds(1)
            saved(repo.saveImport(ReadingImport(ReadingSource.CSV_LIBREVIEW, listOf(glucose("b$n", minutes = n.toLong())))))
        }
        val batches = repo.observeRecentImports().first()
        assertEquals(20, batches.size)
        val newest = batches.first()
        assertEquals(ReadingSource.CSV_LIBREVIEW, newest.source)
        assertEquals(ReadingKind.GLUCOSE, newest.kind)
        assertEquals(clock, newest.importedAt)
        assertEquals(base.plusSeconds(21 * 60), newest.from)
        assertEquals(newest.from, newest.to)
    }

    // Lock and cancellation

    @Test
    fun aLockInsideTheTransactionLeavesAllOrNothing() {
        val lockJob = newJob()
        var statements = 0
        val db = file("reading-lock") { sql, _ -> if (sql.startsWith("INSERT OR IGNORE") && ++statements == 1_500) lockJob.cancel() }
        val locked = repository(db, lockJob)
        val keys = Array(2_500) { "k$it" }
        val outcome = runBlocking { locked.saveImport(import(ReadingSource.CSV_METER, *keys)) }
        db.close()
        val reopened = file("reading-lock")
        val rows = count(reopened)
        assertTrue("outcome $outcome with $rows rows", (outcome is ImportResult.Saved && rows == 2_500) || (outcome == ImportResult.Locked && rows == 0))
        assertEquals(ImportResult.Locked, outcome)
    }

    @Test
    fun aCancelledVaultGivesLockedEverywhere() = runBlocking {
        job.cancel()
        assertEquals(ImportResult.Locked, repo.saveImport(import(ReadingSource.CSV_METER, "a")))
        assertEquals(ReadingSaveResult.Locked, repo.saveManual(null, glucose(null)))
        assertEquals(DeleteResult.Locked, repo.delete("x"))
        assertEquals(BatchDeleteResult.Locked, repo.deleteBatch("x"))
        assertEquals(SettingSaveResult.Locked, repo.saveSetting(GlucoseSetting.DEFAULT))
        assertEquals(0, count())
    }

    @Test
    fun aClosedDatabaseGivesLocked() = runBlocking {
        database.close()
        assertEquals(ImportResult.Locked, repo.saveImport(import(ReadingSource.CSV_METER, "a")))
    }

    @Test
    fun aRealFailureIsNotReportedAsLocked() = runBlocking {
        assertEquals(0, count())
        onNewId = { throw IllegalStateException("bug") }
        assertThrows(IllegalStateException::class.java) { runBlocking { repo.saveImport(import(ReadingSource.CSV_METER, "a")) } }
        onNewId = {}
        assertEquals(0, count())
    }

    @Test
    fun aCancelledCallerSeesItsOwnCancellation() {
        val inside = CountDownLatch(1)
        val release = CountDownLatch(1)
        onNewId = {
            inside.countDown()
            release.await(5, TimeUnit.SECONDS)
        }
        val caller = CoroutineScope(Dispatchers.Default).async { repo.saveImport(import(ReadingSource.CSV_METER, "a")) }
        assertTrue(inside.await(5, TimeUnit.SECONDS))
        caller.cancel()
        release.countDown()
        assertThrows(CancellationException::class.java) { runBlocking { caller.await() } }
    }

    // Cross person

    @Test
    fun aRepositoryOfARetiredVaultNeverWritesIntoTheNextPersonsDatabase() = runBlocking {
        val jobA = newJob()
        val dbA = file("person-a")
        val repoA = repository(dbA, jobA)
        jobA.cancel()
        val dbB = file("person-b")
        val repoB = repository(dbB, newJob())
        assertEquals(ImportResult.Locked, repoA.saveImport(import(ReadingSource.CSV_METER, "a", "b")))
        assertEquals(ReadingSaveResult.Locked, repoA.saveManual(null, glucose(null)))
        assertEquals(0, count(dbB))
        assertEquals(0, count(dbA))
        assertEquals(2, saved(repoB.saveImport(import(ReadingSource.CSV_METER, "a", "b"))).inserted)
        assertEquals(2, count(dbB))
    }

    // Settings

    @Test
    fun theSettingDefaultsThenKeepsTheRangeInTheUnitItWasEntered() = runBlocking {
        assertEquals(GlucoseSetting.DEFAULT, repo.observeSetting().first())
        val mmol = GlucoseSetting(GlucoseUnit.MMOL_L, GlucoseRange(BigDecimal("3.9"), BigDecimal("10.0"), GlucoseUnit.MMOL_L))
        assertEquals(SettingSaveResult.Saved, repo.saveSetting(mmol))
        assertEquals(mmol, repo.observeSetting().first())
        val shown = repo.observeSetting().first().range
        assertEquals("10.0", shown.high.toPlainString())
        val mixed = GlucoseSetting(GlucoseUnit.MG_DL, GlucoseRange(BigDecimal("3.9"), BigDecimal("10.0"), GlucoseUnit.MMOL_L))
        assertEquals(SettingSaveResult.Saved, repo.saveSetting(mixed))
        assertEquals(mixed, repo.observeSetting().first())
        assertEquals(
            1,
            database.openHelper.writableDatabase.query("SELECT COUNT(*) FROM glucose_setting").use {
                it.moveToFirst()
                it.getInt(0)
            },
        )
    }

    @Test
    fun anInvalidRangeIsRefusedAndNotStored() = runBlocking {
        val inverted = GlucoseSetting(GlucoseUnit.MG_DL, GlucoseRange(BigDecimal(180), BigDecimal(70), GlucoseUnit.MG_DL))
        val absurd = GlucoseSetting(GlucoseUnit.MG_DL, GlucoseRange(BigDecimal(1), BigDecimal(5_000), GlucoseUnit.MG_DL))
        assertEquals(SettingSaveResult.Invalid, repo.saveSetting(inverted))
        assertEquals(SettingSaveResult.Invalid, repo.saveSetting(absurd))
        assertEquals(GlucoseSetting.DEFAULT, repo.observeSetting().first())
    }

    @Test
    fun aStoredSettingThatIsNotValidReadsAsTheDefaults() = runBlocking {
        val bad = listOf(
            "mg/dL|mg/dL|180|70",
            "stone|mg/dL|70|180",
            "mg/dL|pint|70|180",
            "mg/dL|mg/dL|abc|180",
            "mg/dL|mg/dL|70|",
            "mg/dL|mg/dL|1|5000",
        )
        bad.forEach { row ->
            val (display, unit, low, high) = row.split("|")
            database.openHelper.writableDatabase.execSQL("DELETE FROM glucose_setting")
            database.openHelper.writableDatabase.execSQL("INSERT INTO glucose_setting VALUES (1, '$display', '$unit', '$low', '$high')")
            assertEquals(row, GlucoseSetting.DEFAULT, repo.observeSetting().first())
        }
    }

    // The view-model seam

    @Test
    fun theReadingsDataForwardsEveryCallToItsRepository() = runBlocking {
        val data = RepositoryReadings(repo)
        val id = (data.saveManual(null, glucose(null)) as ReadingSaveResult.Saved).id
        val batch = checkNotNull(saved(data.saveImport(import(ReadingSource.CSV_METER, "a"))).batchId)
        assertEquals(2, data.observeWindow(ReadingKind.GLUCOSE, 0, Long.MAX_VALUE).first().readings.size)
        assertEquals(listOf(batch), data.observeRecentImports().first().map { it.batchId })
        assertEquals(base, data.lastMeasuredAt(ReadingKind.GLUCOSE, ReadingSource.MANUAL))
        assertEquals(SettingSaveResult.Saved, data.saveSetting(GlucoseSetting.DEFAULT))
        assertEquals(GlucoseSetting.DEFAULT, data.observeSetting().first())
        assertEquals(DeleteResult.Deleted, data.delete(id))
        assertEquals(BatchDeleteResult.Deleted(1), data.deleteBatch(batch))
        assertEquals(7, data.inVaultCancellable { 7 })
        val fired = CountDownLatch(1)
        data.onVaultClosed { fired.countDown() }
        job.cancel()
        assertTrue(fired.await(5, TimeUnit.SECONDS))
    }
}
