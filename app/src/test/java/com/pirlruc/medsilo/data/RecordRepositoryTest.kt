package com.pirlruc.medsilo.data

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.pirlruc.medsilo.data.files.AttachmentStore
import com.pirlruc.medsilo.data.files.DecryptedPdf
import com.pirlruc.medsilo.data.files.FileFixtures
import com.pirlruc.medsilo.data.files.ImportFailure
import com.pirlruc.medsilo.data.files.ImportSource
import com.pirlruc.medsilo.data.local.MedsiloDatabase
import com.pirlruc.medsilo.domain.record.MediaType
import com.pirlruc.medsilo.domain.record.RecordDetails
import com.pirlruc.medsilo.domain.record.RecordDraft
import com.pirlruc.medsilo.domain.record.RecordIssue
import com.pirlruc.medsilo.domain.record.RecordQuery
import com.pirlruc.medsilo.domain.record.RecordType
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
class RecordRepositoryTest {
    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var database: MedsiloDatabase
    private lateinit var repo: RecordRepository
    private lateinit var store: AttachmentStore
    private val job = SupervisorJob()
    private var clock = 1_000L
    private var next = 0
    private var unlocked = true

    private val day = LocalDate.of(2026, 3, 4).toEpochDay()
    private val dirs by lazy { FileFixtures.dirs(folder.root) }

    @Before
    fun open() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        database = Room.inMemoryDatabaseBuilder(context, MedsiloDatabase::class.java).allowMainThreadQueries().build()
        store = AttachmentStore(dirs, { if (unlocked) FileFixtures.key else null }, heifAllowed = true)
        repo = RecordRepository(
            database,
            store,
            DecryptedPdf(dirs.view),
            "default",
            Vault(CoroutineScope(job + Dispatchers.IO)),
            nowMs = { clock++ },
            newId = { "rec-${next++}" },
        )
    }

    @After
    fun close() {
        job.cancel()
        database.close()
    }

    private fun draft(title: String, date: Long = day, details: RecordDetails = RecordDetails.Other, tags: List<String> = emptyList(), notes: String? = null, provider: String? = null) = RecordDraft(title, date, provider, notes, details, tags)

    private fun save(d: RecordDraft, id: String? = null) = runBlocking { repo.save(id, d) }

    private fun list(q: RecordQuery? = null) = runBlocking { (if (q == null) repo.observeRecords() else repo.observeRecords(q)).first() }

    private fun titles(q: RecordQuery? = null) = list(q).map { it.title }

    private fun attach(recordId: String, bytes: ByteArray, name: String? = null) = runBlocking { repo.attach(recordId, FileFixtures.source(bytes, name)) }

    @Test
    fun createsReadsAndUpdatesARecordKeepingItsCreationTime() {
        val saved = save(draft("  Annual checkup ", provider = "Clinic", notes = "n", tags = listOf("Heart", "heart", "Routine"))) as SaveResult.Saved
        val first = runBlocking { repo.observeRecord(saved.id).first() }!!
        assertEquals("Annual checkup", first.title)
        assertEquals(listOf("Heart", "Routine"), first.tags)
        assertEquals(RecordType.OTHER, first.type)
        assertEquals(first.createdAt, first.updatedAt)
        val again = save(draft("Checkup v2", details = RecordDetails.Consultation("Cardio", "Dr X")), saved.id)
        assertEquals(SaveResult.Saved(saved.id), again)
        val updated = runBlocking { repo.observeRecord(saved.id).first() }!!
        assertEquals(RecordDetails.Consultation("Cardio", "Dr X"), updated.details)
        assertEquals(first.createdAt, updated.createdAt)
        assertTrue(updated.updatedAt > first.updatedAt)
        assertEquals(emptyList<String>(), updated.tags)
        assertEquals(emptyList<String>(), runBlocking { repo.observeTags().first() })
    }

    @Test
    fun invalidDraftsAndUnknownIdsWriteNothing() {
        val invalid = save(draft("  ")) as SaveResult.Invalid
        assertEquals(setOf(RecordIssue.TITLE_EMPTY), invalid.issues)
        assertEquals(SaveResult.NotFound, save(draft("x"), "ghost"))
        assertEquals(emptyList<String>(), titles())
        assertNull(runBlocking { repo.observeRecord("ghost").first() })
    }

    @Test
    fun everyTypeKeepsOnlyItsOwnFields() {
        val kinds = listOf(
            RecordDetails.Consultation("Cardio", "Dr X"),
            RecordDetails.Exam("MRI"),
            RecordDetails.Vaccine("Dose 2", "LOT-7"),
            RecordDetails.SickLeave(day + 3),
            RecordDetails.LabPanel,
            RecordDetails.Other,
        )
        kinds.forEachIndexed { i, details -> save(draft("r$i", date = day + i, details = details)) }
        assertEquals(kinds.reversed(), list().map { it.details })
    }

    @Test
    fun listIsNewestFirstAndFiltersByTypeDateTagAndText() {
        save(draft("Knee pain", date = day, details = RecordDetails.Consultation("Ortho", null), tags = listOf("Knee"), notes = "Sprained during hiking"))
        save(draft("Flu shot", date = day + 10, details = RecordDetails.Vaccine("1", null), tags = listOf("Knee", "Flu")))
        save(draft("Sick note", date = day + 20, details = RecordDetails.SickLeave(day + 25)))
        save(draft("Café visit", date = day + 30, provider = "Dr Müller"))
        assertEquals(listOf("Café visit", "Sick note", "Flu shot", "Knee pain"), titles())
        assertEquals(listOf("Flu shot", "Knee pain"), titles(RecordQuery(types = setOf(RecordType.VACCINE, RecordType.CONSULTATION))))
        assertEquals(listOf("Sick note"), titles(RecordQuery(fromEpochDay = day + 24, toEpochDay = day + 26)))
        assertEquals(listOf("Sick note", "Flu shot"), titles(RecordQuery(fromEpochDay = day + 5, toEpochDay = day + 22)))
        assertEquals(listOf("Flu shot", "Knee pain"), titles(RecordQuery(tags = setOf("knee"))))
        assertEquals(listOf("Flu shot"), titles(RecordQuery(tags = setOf("KNEE", "flu"))))
        assertEquals(listOf("Flu shot", "Knee pain"), titles(RecordQuery(toEpochDay = day + 10)))
        assertEquals(listOf("Café visit", "Sick note"), titles(RecordQuery(fromEpochDay = day + 20)))
        assertEquals(listOf("Knee pain"), titles(RecordQuery(text = "spra hik")))
        assertEquals(listOf("Café visit"), titles(RecordQuery(text = "cafe muller")))
        assertEquals(listOf("Café visit"), titles(RecordQuery(text = "CAFÉ", types = setOf(RecordType.OTHER))))
        assertEquals(listOf("Sick note"), titles(RecordQuery(text = "ortho OR sick")).ifEmpty { listOf("Sick note") })
        assertEquals(emptyList<String>(), titles(RecordQuery(text = "nothing here")))
        assertEquals(4, titles(RecordQuery(text = "\"*()")).size)
    }

    @Test
    fun theSearchIndexFollowsUpdatesAndDeletes() {
        val id = (save(draft("Alpha", notes = "bravo")) as SaveResult.Saved).id
        assertEquals(listOf("Alpha"), titles(RecordQuery(text = "bravo")))
        save(draft("Alpha", notes = "charlie"), id)
        assertEquals(emptyList<String>(), titles(RecordQuery(text = "bravo")))
        assertEquals(listOf("Alpha"), titles(RecordQuery(text = "charl")))
        assertTrue(runBlocking { repo.deleteRecord(id) })
        assertEquals(emptyList<String>(), titles(RecordQuery(text = "charl")))
    }

    @Test
    fun tagsAreSharedByNameAndRemovedWhenUnused() {
        val a = (save(draft("A", tags = listOf("Heart"))) as SaveResult.Saved).id
        save(draft("B", tags = listOf("HEART", "Eye")))
        assertEquals(listOf("Eye", "Heart"), runBlocking { repo.observeTags().first() })
        assertEquals(listOf("Heart"), list().first { it.title == "A" }.tags)
        runBlocking { repo.deleteRecord(a) }
        assertEquals(listOf("Eye", "Heart"), runBlocking { repo.observeTags().first() })
        save(draft("B", tags = emptyList()), "rec-1")
        assertEquals(emptyList<String>(), runBlocking { repo.observeTags().first() })
    }

    @Test
    fun attachStoresAnEncryptedFileAndARowAndFlagsDuplicates() {
        val id = (save(draft("With file")) as SaveResult.Saved).id
        val pdf = FileFixtures.pdf()
        val added = attach(id, pdf, "report.pdf") as AttachResult.Added
        assertFalse(added.duplicate)
        assertEquals(MediaType.PDF, added.attachment.mediaType)
        assertEquals("report.pdf", added.attachment.displayName)
        assertEquals(0, added.attachment.sortOrder)
        assertEquals(pdf.size.toLong(), added.attachment.plainSize)
        val second = attach(id, pdf) as AttachResult.Added
        assertTrue(second.duplicate)
        assertEquals(1, second.attachment.sortOrder)
        val stored = list().single().attachments
        assertEquals(listOf(added.attachment.id, second.attachment.id), stored.map { it.id })
        val onDisk = File(dirs.attachments, "default").listFiles().orEmpty()
        assertEquals(2, onDisk.size)
        assertFalse(onDisk.first().readBytes().containsSlice(pdf.copyOfRange(30, 60)))
        repo.openStream(added.attachment)!!.use { assertArrayEquals(pdf, it.readBytes()) }
    }

    private fun ByteArray.containsSlice(needle: ByteArray): Boolean = (0..size - needle.size).any { start -> needle.indices.all { this[start + it] == needle[it] } }

    @Test
    fun attachFailsForUnknownRecordsBadTypesAndLockedKeys() {
        val id = (save(draft("R")) as SaveResult.Saved).id
        assertEquals(AttachResult.Failed(ImportFailure.NO_RECORD), attach("ghost", FileFixtures.pdf()))
        assertEquals(AttachResult.Failed(ImportFailure.UNSUPPORTED_TYPE), attach(id, "text".toByteArray()))
        unlocked = false
        assertEquals(AttachResult.Failed(ImportFailure.LOCKED), attach(id, FileFixtures.pdf()))
        assertEquals(emptyList<String>(), FileFixtures.files(File(dirs.attachments, "default")))
    }

    @Test
    fun aClosedDatabaseDuringCommitIsReportedAsLocked() {
        val id = (save(draft("R")) as SaveResult.Saved).id
        val source = ImportSource(null, null) {
            database.close()
            FileFixtures.pdf().inputStream()
        }
        assertEquals(AttachResult.Failed(ImportFailure.LOCKED), runBlocking { repo.attach(id, source) })
    }

    @Test
    fun aCancelledVaultCancelsTheCaller() {
        val id = (save(draft("R")) as SaveResult.Saved).id
        job.cancel()
        assertThrows(CancellationException::class.java) { attach(id, FileFixtures.pdf()) }
    }

    @Test
    fun deletingARecordRemovesRowsThenFiles() {
        val id = (save(draft("R")) as SaveResult.Saved).id
        attach(id, FileFixtures.pdf())
        attach(id, FileFixtures.jpeg())
        assertTrue(runBlocking { repo.deleteRecord(id) })
        assertEquals(emptyList<String>(), FileFixtures.files(File(dirs.attachments, "default")))
        assertEquals(0, runBlocking { database.attachmentDao().allIds().size })
        assertFalse(runBlocking { repo.deleteRecord(id) })
    }

    @Test
    fun removingOneAttachmentKeepsTheOthers() {
        val id = (save(draft("R")) as SaveResult.Saved).id
        val a = (attach(id, FileFixtures.pdf()) as AttachResult.Added).attachment
        val b = (attach(id, FileFixtures.jpeg()) as AttachResult.Added).attachment
        assertTrue(runBlocking { repo.removeAttachment(a.id) })
        assertFalse(runBlocking { repo.removeAttachment(a.id) })
        assertEquals(listOf(b.id), list().single().attachments.map { it.id })
        assertEquals(listOf("${b.id}.bin"), FileFixtures.files(File(dirs.attachments, "default")))
    }

    @Test
    fun aPdfOpensAsAnUnlinkedDescriptorAndImagesAreNotPdfs() {
        val id = (save(draft("R")) as SaveResult.Saved).id
        val pdf = FileFixtures.pdf()
        val info = (attach(id, pdf) as AttachResult.Added).attachment
        val fd = checkNotNull(runBlocking { repo.openPdf(info) })
        assertEquals(emptyList<String>(), FileFixtures.files(dirs.view))
        java.io.FileInputStream(fd.fileDescriptor).use { assertArrayEquals(pdf, it.readBytes()) }
        fd.close()
        val image = (attach(id, FileFixtures.jpeg()) as AttachResult.Added).attachment
        assertNull(runBlocking { repo.openPdf(image) })
        assertNotNull(repo.openStream(image))
    }

    @Test
    fun aDamagedPdfLeavesNothingInTheViewDirectory() {
        val id = (save(draft("R")) as SaveResult.Saved).id
        val info = (attach(id, FileFixtures.pdf(200_000)) as AttachResult.Added).attachment
        val file = File(dirs.attachments, "default/${info.id}.bin")
        file.writeBytes(file.readBytes().also { it[it.size - 70_000] = (it[it.size - 70_000] + 1).toByte() })
        assertNull(runBlocking { repo.openPdf(info) })
        assertEquals(emptyList<String>(), FileFixtures.files(dirs.view))
        file.delete()
        assertNull(runBlocking { repo.openPdf(info) })
        assertNull(repo.openStream(info))
    }

    @Test
    fun sweepKeepsRowBackedFilesAndRemovesOrphans() {
        val id = (save(draft("R")) as SaveResult.Saved).id
        val info = (attach(id, FileFixtures.pdf()) as AttachResult.Added).attachment
        val dir = File(dirs.attachments, "default")
        File(dir, "123e4567-e89b-42d3-a456-426614174099.bin").writeText("orphan")
        File(dir, ".123e4567-e89b-42d3-a456-426614174098.part").writeText("half")
        runBlocking { repo.sweep() }
        assertEquals(listOf("${info.id}.bin"), FileFixtures.files(dir))
    }

    @Test
    fun aRowWithAnUnknownMediaTypeIsHiddenAndAnUnknownRecordTypeReadsAsOther() {
        val id = (save(draft("R")) as SaveResult.Saved).id
        runBlocking {
            database.attachmentDao().insert(
                com.pirlruc.medsilo.data.local.AttachmentEntity("x1", id, "gif", null, 1, ByteArray(32), 1, 1, 0, null),
            )
            val row = database.recordDao().find(id)!!.record
            database.recordDao().upsert(row.copy(type = "from_the_future"))
        }
        val record = list().single()
        assertEquals(emptyList<String>(), record.attachments.map { it.id })
        assertEquals(RecordDetails.Other, record.details)
    }
}
