package com.pirlruc.medsilo.data

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.pirlruc.medsilo.data.files.AttachmentStore
import com.pirlruc.medsilo.data.files.DecryptedPdf
import com.pirlruc.medsilo.data.files.FileFixtures
import com.pirlruc.medsilo.data.local.LabResultEntity
import com.pirlruc.medsilo.data.local.MedsiloDatabase
import com.pirlruc.medsilo.domain.lab.Comparator
import com.pirlruc.medsilo.domain.lab.LabIssue
import com.pirlruc.medsilo.domain.lab.LabResultDraft
import com.pirlruc.medsilo.domain.lab.OcrText
import com.pirlruc.medsilo.domain.record.RecordDetails
import com.pirlruc.medsilo.domain.record.RecordDraft
import com.pirlruc.medsilo.domain.record.RecordIssue
import com.pirlruc.medsilo.domain.record.RecordQuery
import com.pirlruc.medsilo.domain.record.RecordValidator
import java.math.BigDecimal
import java.time.LocalDate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class LabResultRepositoryTest {
    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var database: MedsiloDatabase
    private lateinit var repo: RecordRepository
    private val job = SupervisorJob()
    private var clock = 1_000L
    private var next = 0
    private var onNewId: () -> Unit = {}
    private val day = LocalDate.of(2026, 3, 4).toEpochDay()
    private val dirs by lazy { FileFixtures.dirs(folder.root) }
    private val extra = mutableListOf<MedsiloDatabase>()

    @Before
    fun open() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        database = Room.inMemoryDatabaseBuilder(context, MedsiloDatabase::class.java).allowMainThreadQueries().build()
        repo = repoOf(database)
    }

    @After
    fun close() {
        job.cancel()
        database.close()
        extra.forEach { it.close() }
    }

    private fun repoOf(db: MedsiloDatabase) = RecordRepository(
        db,
        AttachmentStore(dirs, { FileFixtures.key }, heifAllowed = true),
        DecryptedPdf(dirs.view),
        "default",
        Vault(CoroutineScope(job + Dispatchers.IO)),
        nowMs = { clock++ },
        newId = {
            onNewId()
            "id-${next++}"
        },
    )

    private fun record(title: String = "Synthetic panel", provider: String? = null) = (runBlocking { repo.save(null, RecordDraft(title, day, provider, null, RecordDetails.LabPanel)) } as SaveResult.Saved).id

    private fun file(recordId: String, size: Int = 100): String = (runBlocking { repo.attach(recordId, FileFixtures.source(FileFixtures.pdf(size))) } as AttachResult.Added).attachment.id

    private fun lab(
        name: String = "Glicose",
        value: String = "95",
        unit: String = "mg/dL",
        low: String? = "70",
        high: String? = "110",
        comparator: Comparator = Comparator.NONE,
        analyte: String? = "glucose",
    ) = LabResultDraft(analyte, name, comparator, value, unit, low, high)

    private fun fromFile(recordId: String, attachmentId: String, rows: List<LabResultDraft>, text: String? = null, header: RecordHeaderPatch = RecordHeaderPatch()) = runBlocking { repo.saveLabReview(LabReviewSave.FromAttachment(recordId, attachmentId, rows, text, header)) }

    private fun editAll(recordId: String, rows: List<EditedRow>) = runBlocking { repo.saveLabReview(LabReviewSave.EditAll(recordId, rows)) }

    private fun rows(recordId: String) = runBlocking { repo.observeLabResults(recordId).first() }

    private fun names(recordId: String) = rows(recordId).map { it.rawName }

    private fun storedText(attachmentId: String) = runBlocking { database.attachmentDao().find(attachmentId)?.extractedText }

    private fun found(text: String) = runBlocking { repo.observeRecords(RecordQuery(text = text)).first().map { it.id } }

    @Test
    fun savesRowsTextAndHeaderInOneTransaction() {
        val id = record()
        val a = file(id)
        val result = fromFile(id, a, listOf(lab(), lab("Creatinina", "0,9", "mg/dL", "0,6", "1,2", analyte = "creatinine")), "Glicose 95\nCreatinina 0,9", RecordHeaderPatch(day + 5, "Lab Example"))
        assertEquals(LabSaveResult.Saved(2), result)
        val saved = rows(id)
        assertEquals(listOf("Glicose", "Creatinina"), saved.map { it.rawName })
        assertEquals(listOf(0, 1), saved.map { it.sortOrder })
        assertEquals(listOf(a, a), saved.map { it.attachmentId })
        assertEquals(BigDecimal("0.9"), saved[1].value)
        val header = runBlocking { repo.observeRecord(id).first() }!!
        assertEquals(day + 5, header.dateEpochDay)
        assertEquals("Lab Example", header.provider)
        assertEquals("Synthetic panel", header.title)
        assertEquals("Glicose 95\nCreatinina 0,9", storedText(a))
        assertEquals(listOf(id), found("creatinina"))
    }

    @Test
    fun trendsReadConfirmedResultsByRecordDateAndOmitUnknownOrDamagedRows() {
        val older = record("Older")
        val newer = (runBlocking { repo.save(null, RecordDraft("Newer", day + 30, null, null, RecordDetails.LabPanel)) } as SaveResult.Saved).id
        editAll(newer, listOf(EditedRow(lab(value = "110"), null), EditedRow(lab("Creatinina", "0,9", "mg/dL", "0,6", "1,2", analyte = "creatinine"), null)))
        editAll(older, listOf(EditedRow(lab(value = "90"), null), EditedRow(lab("Free text", "1", "x", null, null, analyte = null), null)))
        val trendable = runBlocking { repo.observeTrendable().first() }
        assertEquals(listOf("creatinine" to 1, "glucose" to 2), trendable.map { it.analyte.id to it.results }.sortedBy { it.first })
        assertEquals(day + 30, trendable.first { it.analyte.id == "glucose" }.lastEpochDay)
        val trend = checkNotNull(runBlocking { repo.observeTrend("glucose").first() })
        assertEquals(listOf(BigDecimal("90"), BigDecimal("110")), trend.points.map { it.value })
        assertEquals(listOf(day, day + 30), trend.points.map { it.epochDay })
        assertNull(runBlocking { repo.observeTrend("nope").first() })
        database.openHelper.writableDatabase.execSQL(
            "INSERT INTO lab_result VALUES ('bad', '$older', NULL, 9, 'glucose', 'x', '~', '1', 'mg/dL', NULL, NULL, 0, 0)",
        )
        assertEquals(2, checkNotNull(runBlocking { repo.observeTrend("glucose").first() }).points.size)
        assertEquals(emptyList<String>(), runBlocking { repo.observeTrend("hemoglobin").first() }?.points?.map { it.resultId })
    }

    @Test
    fun oneInvalidRowWritesNothing() {
        val id = record()
        val a = file(id)
        fromFile(id, a, listOf(lab(name = "Old")), "old text")
        val result = fromFile(id, a, listOf(lab(), lab(value = "abc"), lab(name = " ")), "new text", RecordHeaderPatch(provider = "New lab"))
        assertEquals(LabSaveResult.Invalid(rows = mapOf(1 to setOf(LabIssue.VALUE_INVALID), 2 to setOf(LabIssue.NAME_BLANK))), result)
        assertEquals(listOf("Old"), names(id))
        assertEquals("old text", storedText(a))
        assertNull(runBlocking { repo.observeRecord(id).first() }!!.provider)
        assertEquals(LabSaveResult.Invalid(rows = mapOf(0 to setOf(LabIssue.RANGE_INVERTED))), editAll(id, listOf(EditedRow(lab(low = "9", high = "1"), null))))
    }

    @Test
    fun aHeaderThatBreaksTheRecordRulesWritesNothing() {
        val id = record()
        val a = file(id)
        val result = fromFile(id, a, listOf(lab()), "text", RecordHeaderPatch(dateEpochDay = RecordValidator.MAX_DAY + 1))
        assertEquals(LabSaveResult.Invalid(record = setOf(RecordIssue.DATE_OUT_OF_RANGE)), result)
        assertEquals(emptyList<String>(), names(id))
        assertNull(storedText(a))
        assertEquals(day, runBlocking { repo.observeRecord(id).first() }!!.dateEpochDay)
        assertEquals(LabSaveResult.Saved(1), fromFile(id, a, listOf(lab()), null, RecordHeaderPatch(dateEpochDay = day, provider = null)))
    }

    @Test
    fun theRowLimitCountsRowsThatStay() {
        val id = record()
        val a = file(id)
        val b = file(id, 120)
        val many = List(LAB_LIMIT - 1) { lab(name = "Row $it") }
        assertEquals(LabSaveResult.Saved(LAB_LIMIT - 1), fromFile(id, a, many))
        assertEquals(LabSaveResult.Invalid(batch = setOf(LabIssue.TOO_MANY_ROWS)), fromFile(id, b, listOf(lab(), lab())))
        assertEquals(LAB_LIMIT - 1, rows(id).size)
        assertEquals(LabSaveResult.Saved(LAB_LIMIT), fromFile(id, a, many + lab()))
        assertEquals(LabSaveResult.Invalid(batch = setOf(LabIssue.TOO_MANY_ROWS)), editAll(id, List(LAB_LIMIT + 1) { EditedRow(lab(), null) }))
        assertEquals(LAB_LIMIT, rows(id).size)
    }

    @Test
    fun readingAgainReplacesOnlyTheSameFilesRowsAndAppends() {
        val id = record()
        val a = file(id)
        val b = file(id, 120)
        editAll(id, listOf(EditedRow(lab("A1"), a), EditedRow(lab("A2"), a), EditedRow(lab("B1"), b), EditedRow(lab("Manual"), null)))
        assertEquals(LabSaveResult.Saved(1), fromFile(id, a, listOf(lab("A3"))))
        assertEquals(listOf("B1", "Manual", "A3"), names(id))
        assertEquals(listOf(2, 3, 4), rows(id).map { it.sortOrder })
        assertEquals(listOf(b, null, a), rows(id).map { it.attachmentId })
    }

    @Test
    fun editAllReplacesEverythingAndKeepsSourcesOrDropsVanishedOnes() {
        val id = record()
        val a = file(id)
        fromFile(id, a, listOf(lab("Old")))
        val result = editAll(id, listOf(EditedRow(lab("N1"), a), EditedRow(lab("N2"), "gone"), EditedRow(lab("N3"), null)))
        assertEquals(LabSaveResult.Saved(3), result)
        assertEquals(listOf("N1", "N2", "N3"), names(id))
        assertEquals(listOf(a, null, null), rows(id).map { it.attachmentId })
        assertEquals(listOf(0, 1, 2), rows(id).map { it.sortOrder })
    }

    @Test
    fun aRepeatedCallLeavesTheSameVisibleRows() {
        val id = record()
        val a = file(id)
        val request = listOf(lab("X"), lab("Y"))
        fromFile(id, a, request, "same")
        val first = rows(id)
        fromFile(id, a, request, "same")
        val second = rows(id)
        assertEquals(first.map { it.copy(id = "") }, second.map { it.copy(id = "") })
        assertEquals("same", storedText(a))
        editAll(id, second.map { EditedRow(lab(it.rawName), it.attachmentId) })
        editAll(id, second.map { EditedRow(lab(it.rawName), it.attachmentId) })
        assertEquals(listOf("X", "Y"), names(id))
    }

    @Test
    fun nullTextClearsTheColumnAndTheSearch() {
        val id = record()
        val a = file(id)
        fromFile(id, a, listOf(lab()), "Hemoglobina baixa")
        assertEquals(listOf(id), found("hemoglobina"))
        fromFile(id, a, listOf(lab()), null)
        assertNull(storedText(a))
        assertEquals(emptyList<String>(), found("hemoglobina"))
    }

    @Test
    fun textOverTheCapIsStoredCapped() {
        val id = record()
        val a = file(id)
        val long = "linha de texto\n".repeat(10_000)
        fromFile(id, a, emptyList(), long)
        val stored = storedText(a)!!
        assertTrue(stored.toByteArray().size <= OcrText.MAX_STORED_BYTES)
        assertEquals(OcrText.capForStorage(long), stored)
    }

    @Test
    fun aRecordDeletedBeforeTheSaveGivesNoRecordAndWritesNothing() {
        val id = record()
        val a = file(id)
        assertTrue(runBlocking { repo.deleteRecord(id) })
        assertEquals(LabSaveResult.NoRecord, fromFile(id, a, listOf(lab())))
        assertEquals(LabSaveResult.NoRecord, editAll(id, listOf(EditedRow(lab(), null))))
        assertEquals(0, runBlocking { database.labResultDao().nextOrder(id) })
    }

    @Test
    fun aRecordDeletedAfterTheSaveTakesItsRowsWithIt() {
        val id = record()
        val a = file(id)
        fromFile(id, a, listOf(lab()))
        runBlocking { repo.deleteRecord(id) }
        assertEquals(emptyList<String>(), names(id))
    }

    @Test
    fun aFileThatIsGoneOrNotThisRecordsGivesAttachmentGone() {
        val id = record()
        val other = record("Other")
        val a = file(id)
        val foreign = file(other, 150)
        runBlocking { repo.removeAttachment(a) }
        assertEquals(LabSaveResult.AttachmentGone, fromFile(id, a, listOf(lab())))
        assertEquals(LabSaveResult.AttachmentGone, fromFile(id, foreign, listOf(lab())))
        assertEquals(emptyList<String>(), names(id))
        assertNull(storedText(foreign))
    }

    @Test
    fun removingTheFileLaterTurnsItsRowsIntoManualRows() {
        val id = record()
        val a = file(id)
        fromFile(id, a, listOf(lab("Kept")))
        runBlocking { repo.removeAttachment(a) }
        assertEquals(listOf("Kept"), names(id))
        assertEquals(listOf<String?>(null), rows(id).map { it.attachmentId })
    }

    @Test
    fun aLockInsideTheTransactionLeavesAllOrNothing() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val file = Room.databaseBuilder(context, MedsiloDatabase::class.java, "lab-lock").allowMainThreadQueries().build()
        val lockedJob = SupervisorJob()
        val locked = RecordRepository(
            file,
            AttachmentStore(dirs, { FileFixtures.key }, heifAllowed = true),
            DecryptedPdf(dirs.view),
            "default",
            Vault(CoroutineScope(lockedJob + Dispatchers.IO)),
            newId = {
                onNewId()
                "lock-${next++}"
            },
        )
        val id = (runBlocking { locked.save(null, RecordDraft("Locked", day, null, null, RecordDetails.LabPanel)) } as SaveResult.Saved).id
        val a = (runBlocking { locked.attach(id, FileFixtures.source(FileFixtures.pdf())) } as AttachResult.Added).attachment.id
        var calls = 0
        // What a lock does: cancel the vault while the save is writing, then close the database.
        onNewId = { if (++calls == 2) lockedJob.cancel() }
        val outcome = runBlocking { locked.saveLabReview(LabReviewSave.FromAttachment(id, a, listOf(lab("A"), lab("B"), lab("C")), "text")) }
        onNewId = {}
        file.close()
        val reopened = Room.databaseBuilder(context, MedsiloDatabase::class.java, "lab-lock").allowMainThreadQueries().build()
        extra += reopened
        val stored = runBlocking { reopened.labResultDao().observe(id).first() }
        val text = runBlocking { reopened.attachmentDao().find(a)?.extractedText }
        assertTrue("outcome $outcome with ${stored.size} rows", (outcome == LabSaveResult.Saved(3) && stored.size == 3 && text == "text") || (outcome == LabSaveResult.Locked && stored.isEmpty() && text == null))
    }

    @Test
    fun aCancelledVaultGivesLocked() {
        val id = record()
        val a = file(id)
        job.cancel()
        assertEquals(LabSaveResult.Locked, fromFile(id, a, listOf(lab())))
    }

    @Test
    fun aClosedDatabaseGivesLockedButOtherFailuresPropagate() {
        val id = record()
        val a = file(id)
        database.close()
        assertEquals(LabSaveResult.Locked, fromFile(id, a, listOf(lab())))
    }

    @Test
    fun aRealFailureInsideTheTransactionIsNotReportedAsLocked() {
        val id = record()
        val a = file(id)
        onNewId = { throw IllegalStateException("bug") }
        assertThrows(IllegalStateException::class.java) { fromFile(id, a, listOf(lab())) }
        onNewId = {}
        assertEquals(emptyList<String>(), names(id))
    }

    @Test
    fun aCancelledCallerSeesItsOwnCancellation() {
        val id = record()
        val a = file(id)
        val inside = CountDownLatch(1)
        val release = CountDownLatch(1)
        onNewId = {
            inside.countDown()
            release.await(5, TimeUnit.SECONDS)
        }
        val caller = CoroutineScope(Dispatchers.Default).async { repo.saveLabReview(LabReviewSave.FromAttachment(id, a, listOf(lab()), null)) }
        assertTrue(inside.await(5, TimeUnit.SECONDS))
        caller.cancel()
        release.countDown()
        assertThrows(CancellationException::class.java) { runBlocking { caller.await() } }
    }

    @Test
    fun whatWasSavedComesBackExactly() {
        val id = record()
        val a = file(id)
        val drafts = listOf(
            lab("Exact", "13.50", "g/dL", "12.0", "17.5"),
            lab("Less", "5", "mg/L", null, "10", Comparator.LT),
            lab("Le", "5", "mg/L", "1", null, Comparator.LE),
            lab("Gt", "7", "U/L", null, null, Comparator.GT, analyte = null),
            lab("Ge", "-0.25", "", null, null, Comparator.GE),
        )
        fromFile(id, a, drafts)
        val back = rows(id)
        assertEquals(listOf("13.50", "5", "5", "7", "-0.25"), back.map { it.value.toPlainString() })
        assertEquals(listOf(Comparator.NONE, Comparator.LT, Comparator.LE, Comparator.GT, Comparator.GE), back.map { it.comparator })
        assertEquals(listOf("12.0", null, "1", null, null), back.map { it.reference?.low?.toPlainString() })
        assertEquals(listOf("17.5", "10", null, null, null), back.map { it.reference?.high?.toPlainString() })
        assertEquals(listOf("glucose", "glucose", "glucose", null, "glucose"), back.map { it.analyteId })
        assertEquals(listOf("g/dL", "mg/L", "mg/L", "U/L", ""), back.map { it.unit })
        assertNull(back[3].reference)
        assertEquals("12.0 - 17.5", back[0].reference?.printed)
    }

    @Test
    fun openFlagsRoundTripThroughTheRow() {
        val id = record()
        val a = file(id)
        runBlocking {
            database.labResultDao().insertAll(
                listOf(LabResultEntity("open", id, a, 0, null, "Open", "", "3", "u", "1", "5", refLowOpen = true, refHighOpen = true)),
            )
        }
        val reference = rows(id).single().reference!!
        assertTrue(reference.lowOpen && reference.highOpen)
    }

    @Test
    fun aStoredRowThatNoLongerValidatesIsLeftOut() {
        val id = record()
        val a = file(id)
        fromFile(id, a, listOf(lab("Good")))
        runBlocking {
            database.labResultDao().insertAll(
                listOf(
                    LabResultEntity("bad-cmp", id, a, 5, null, "Bad", "~", "3", "u", null, null, false, false),
                    LabResultEntity("bad-value", id, a, 6, null, "Worse", "", "1e5", "u", null, null, false, false),
                ),
            )
        }
        assertEquals(listOf("Good"), names(id))
    }

    private companion object {
        const val LAB_LIMIT = 300
    }
}
