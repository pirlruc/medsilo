package com.pirlruc.medsilo.data.files

import com.pirlruc.medsilo.domain.record.MediaType
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AttachmentStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val events = mutableListOf<String>()
    private var failing: File? = null
    private val recorder = object : com.pirlruc.medsilo.data.security.StorageSync {
        override fun file(file: File): Boolean = true

        override fun directory(directory: File): Boolean {
            events += directory.name
            return directory != failing
        }
    }

    private val ids = ArrayDeque<String>()
    private var keyAvailable = true
    private var free = Long.MAX_VALUE
    private var heif = true
    private var limit = 50L * 1024 * 1024
    private val issued = mutableListOf<ByteArray>()
    private val dirs by lazy { FileFixtures.dirs(folder.root) }
    private val store by lazy {
        AttachmentStore(
            dirs,
            { if (keyAvailable) FileFixtures.key.also { issued += it } else null },
            heifAllowed = heif,
            freeSpace = { free },
            maxPlain = limit,
            newId = { ids.removeFirst() },
            sync = recorder,
        )
    }

    private fun id(n: Int) = "123e4567-e89b-42d3-a456-4266141740%02d".format(n)

    private fun person(p: String = "default") = File(dirs.attachments, p)

    private fun names(p: String = "default") = FileFixtures.files(person(p))

    private fun import(source: ImportSource, p: String = "default", commit: suspend (StoredFile) -> Unit = {}): ImportOutcome<Unit> = runBlocking { store.import(p, source, commit) }

    @Test
    fun wipeSyncsThePersonFolderThenTheRootAndAFailedRootSyncAnswersFalse() {
        FileFixtures.write(File(person("p1"), "a.bin"), "x")
        assertTrue(store.wipe("p1"))
        assertEquals(listOf("p1", "attachments"), events)
        assertFalse(person("p1").exists())
        FileFixtures.write(File(person("p2"), "a.bin"), "x")
        failing = dirs.attachments
        assertFalse(store.wipe("p2"))
        failing = null
        assertTrue(store.wipe("p2"))
        assertTrue(store.wipe("nobody"))
    }

    @Test
    fun importSyncsTheFolderBeforeTheCommitAndAFailedSyncLeavesNoFile() {
        ids += id(1)
        var committed = false
        val outcome = import(ImportSource(null, "a.pdf") { FileFixtures.pdf().inputStream() }) { committed = events.isNotEmpty() }
        assertTrue(outcome is ImportOutcome.Imported)
        assertTrue(committed)
        assertEquals(listOf("default", "attachments", folder.root.name), events)
        ids += id(2)
        failing = person("default")
        var ran = false
        val failed = import(ImportSource(null, "b.pdf") { FileFixtures.pdf().inputStream() }) { ran = true }
        assertEquals(ImportFailure.UNREADABLE, (failed as ImportOutcome.Failed).reason)
        assertFalse(ran)
        assertEquals(listOf(id(1) + ".bin"), names())
    }

    @Test
    fun anImportAfterARefusedOneStillSyncsTheFolderAndItsParents() {
        ids += id(2)
        val refused = import(ImportSource(null, "a.txt") { "plain text".byteInputStream() })
        assertTrue(refused is ImportOutcome.Failed)
        events.clear()
        ids += id(1)
        assertTrue(import(ImportSource(null, "a.pdf") { FileFixtures.pdf().inputStream() }) is ImportOutcome.Imported<*>)
        assertEquals(listOf("default", "attachments", folder.root.name), events)
    }

    @Test
    fun importWritesOneBinAndCommitsUnderTheSameLock() {
        ids += id(1)
        val plain = FileFixtures.pdf()
        var committed: StoredFile? = null
        val outcome = import(FileFixtures.source(plain)) {
            committed = it
            assertEquals(listOf("${id(1)}.bin"), names())
        }
        val file = (outcome as ImportOutcome.Imported<*>).file
        assertSame(file, committed)
        assertEquals(MediaType.PDF, file.mediaType)
        assertEquals(plain.size.toLong(), file.plainSize)
        assertEquals(listOf("${id(1)}.bin"), names())
        assertTrue(issued.all { key -> key.all { it == 0.toByte() } })
        store.open("default", id(1), file.plainSize)!!.use { assertArrayEquals(plain, it.readBytes()) }
    }

    private fun assertSame(a: Any?, b: Any?) = assertTrue(a === b)

    @Test
    fun theTypeComesFromTheBytesNotFromTheName() {
        ids += id(2)
        val outcome = import(FileFixtures.source(FileFixtures.jpeg(), displayName = "scan.pdf"))
        assertEquals(MediaType.JPEG, (outcome as ImportOutcome.Imported<*>).file.mediaType)
    }

    @Test
    fun refusesDisallowedTypesAndUnreadableSources() {
        ids += id(3)
        ids += id(4)
        ids += id(5)
        assertEquals(ImportOutcome.Failed(ImportFailure.UNSUPPORTED_TYPE), import(FileFixtures.source("plain text".toByteArray())))
        assertEquals(ImportOutcome.Failed(ImportFailure.UNREADABLE), import(ImportSource(1, null) { null }))
        val broken = ImportSource(null, null) {
            object : InputStream() {
                override fun read(): Int = throw IOException("disk")
            }
        }
        assertEquals(ImportOutcome.Failed(ImportFailure.UNREADABLE), import(broken))
        assertEquals(emptyList<String>(), names())
    }

    @Test
    fun heifNeedsApi28() {
        heif = false
        ids += id(6)
        val heic = byteArrayOf(0, 0, 0, 24) + "ftypheic".toByteArray() + ByteArray(20)
        assertEquals(ImportOutcome.Failed(ImportFailure.UNSUPPORTED_TYPE), import(FileFixtures.source(heic)))
    }

    @Test
    fun sizeLimitIsEnforcedUpFrontAndWhileStreaming() {
        limit = 70_000
        ids += id(7)
        ids += id(8)
        ids += id(9)
        assertEquals(ImportOutcome.Failed(ImportFailure.TOO_LARGE), import(FileFixtures.source(FileFixtures.pdf(80_000))))
        val streamed = import(FileFixtures.source(FileFixtures.pdf(80_000), declared = false))
        assertEquals(ImportOutcome.Failed(ImportFailure.TOO_LARGE), streamed)
        assertEquals(emptyList<String>(), names())
        assertTrue(import(FileFixtures.source(FileFixtures.pdf(60_000))) is ImportOutcome.Imported<*>)
    }

    @Test
    fun refusesWhenFreeSpaceIsBelowTwiceTheSizePlusTenMiB() {
        ids += id(10)
        ids += id(11)
        val plain = FileFixtures.pdf(1000)
        free = 2L * plain.size + 10L * 1024 * 1024 - 1
        assertEquals(ImportOutcome.Failed(ImportFailure.NO_SPACE), import(FileFixtures.source(plain)))
        free += 1
        assertTrue(import(FileFixtures.source(plain)) is ImportOutcome.Imported<*>)
    }

    @Test
    fun lockedStoreRefusesAndOpensNothing() {
        keyAvailable = false
        assertEquals(ImportOutcome.Failed(ImportFailure.LOCKED), import(FileFixtures.source(FileFixtures.pdf())))
        assertNull(store.open("default", id(1), 10))
    }

    @Test
    fun aFailingCommitLeavesNoFileAndRethrows() {
        ids += id(12)
        val error = assertThrows(IllegalStateException::class.java) {
            import(FileFixtures.source(FileFixtures.pdf())) { error("row insert failed") }
        }
        assertEquals("row insert failed", error.message)
        assertEquals(emptyList<String>(), names())
    }

    @Test
    fun aCommitCanRefuseWithAReason() {
        ids += id(13)
        val outcome = import(FileFixtures.source(FileFixtures.pdf())) { throw ImportRefused(ImportFailure.NO_RECORD) }
        assertEquals(ImportOutcome.Failed(ImportFailure.NO_RECORD), outcome)
        assertEquals(emptyList<String>(), names())
    }

    @Test
    fun cancellingMidStreamLeavesAnEmptyDirectoryAndNoRow() = runBlocking {
        ids += id(14)
        var commits = 0
        val big = FileFixtures.pdf(5 * 65_536)
        lateinit var job: kotlinx.coroutines.Job
        var reads = 0
        val source = ImportSource(null, null) { FileFixtures.Hooked(big.inputStream()) { if (++reads == 3) job.cancel() } }
        job = launch(Dispatchers.IO, start = CoroutineStart.LAZY) { store.import("default", source) { commits++ } }
        job.start()
        job.join()
        assertTrue(job.isCancelled)
        assertEquals(0, commits)
        assertEquals(emptyList<String>(), names())
    }

    @Test
    fun openRefusesMissingFilesWrongSizesAndDamage() {
        ids += id(15)
        val plain = FileFixtures.pdf()
        val file = (import(FileFixtures.source(plain)) as ImportOutcome.Imported<*>).file
        assertNull(store.open("default", id(99), file.plainSize))
        assertNull(store.open("default", id(15), file.plainSize + 1))
        assertNull(store.open("anna", id(15), file.plainSize))
        File(person(), "${id(15)}.bin").also { it.writeBytes(it.readBytes().also { b -> b[b.size - 1] = (b[b.size - 1] + 1).toByte() }) }
        val stream = checkNotNull(store.open("default", id(15), file.plainSize))
        assertThrows(IOException::class.java) { stream.use { it.transferTo(OutputStream.nullOutputStream()) } }
    }

    @Test
    fun theChunkHookReachesTheStream() {
        ids += id(16)
        val plain = FileFixtures.pdf(70_000)
        val file = (import(FileFixtures.source(plain)) as ImportOutcome.Imported<*>).file
        val count = AtomicInteger()
        store.open("default", id(16), file.plainSize) { count.incrementAndGet() }!!.use { it.transferTo(OutputStream.nullOutputStream()) }
        assertEquals(2, count.get())
    }

    @Test
    fun deleteIsIdempotentAndOnlyTouchesNamedFiles() {
        ids += id(17)
        ids += id(18)
        import(FileFixtures.source(FileFixtures.pdf()))
        import(FileFixtures.source(FileFixtures.pdf()))
        runBlocking { store.delete("default", listOf(id(17), id(99))) }
        runBlocking { store.delete("default", listOf(id(17))) }
        assertEquals(listOf("${id(18)}.bin"), names())
    }

    @Test
    fun sweepRemovesPartsAndOrphansButKeepsKnownFiles() {
        person().mkdirs()
        File(person(), "${id(20)}.bin").writeText("known")
        File(person(), "${id(21)}.bin").writeText("orphan")
        File(person(), ".${id(22)}.part").writeText("half")
        File(person(), "stray.txt").writeText("x")
        runBlocking { store.sweep("default") { setOf(id(20)) } }
        assertEquals(listOf("${id(20)}.bin"), names())
        runBlocking { store.sweep("nobody") { emptySet() } }
    }

    @Test
    fun sweepWaitsForAnImportThatIsStillCommitting() = runBlocking {
        ids += id(23)
        val inCommit = CompletableDeferred<Unit>()
        val finishCommit = CompletableDeferred<Unit>()
        val rows = mutableSetOf<String>()
        val importing = async(Dispatchers.IO) {
            store.import("default", FileFixtures.source(FileFixtures.pdf())) { file ->
                inCommit.complete(Unit)
                finishCommit.await()
                rows += file.id
            }
        }
        inCommit.await()
        val sweeping = launch(Dispatchers.IO) { store.sweep("default") { rows.toSet() } }
        repeat(20) { yield() }
        assertTrue(sweeping.isActive)
        finishCommit.complete(Unit)
        importing.await()
        sweeping.join()
        assertEquals(listOf("${id(23)}.bin"), names())
    }

    @Test
    fun startupSweepDropsUnknownPeopleOldCaptureFilesAndViewScratch() {
        FileFixtures.write(File(person("default"), "keep.bin"), "a")
        FileFixtures.write(File(person("gone"), "x.bin"), "a")
        dirs.capture.mkdirs()
        val old = File(dirs.capture, "old.jpg").apply { writeText("x") }
        val fresh = File(dirs.capture, "new.jpg").apply { writeText("x") }
        old.setLastModified(1_000L)
        fresh.setLastModified(1_000_000L + 14 * 60 * 1000)
        FileFixtures.write(File(dirs.view, "x.pdf"), "plain")
        store.startupSweep(setOf("default"), { false }, nowMs = 1_000_000L + 15 * 60 * 1000)
        assertEquals(listOf("default"), FileFixtures.files(dirs.attachments))
        assertEquals(listOf("new.jpg"), FileFixtures.files(dirs.capture))
        assertFalse(dirs.view.exists())
        store.startupSweep(emptySet(), { false }, 0L)
    }

    @Test
    fun wipeRemovesAPersonsDirectoryAndPathsStayInsideTheRoot() {
        FileFixtures.write(File(person("anna"), "x.bin"), "a")
        store.wipe("anna")
        assertFalse(person("anna").exists())
        assertThrows(IllegalArgumentException::class.java) { store.wipe("../x") }
        assertThrows(IllegalArgumentException::class.java) { store.wipe("") }
        assertThrows(IllegalArgumentException::class.java) { store.open("default", "../../etc", 1) }
        assertNotNull(AttachmentPaths(dirs.attachments).root())
    }

    @Test
    fun startupSweepOnlyWipesPeopleMissingFromTheRegistryAndTheKeyring() {
        listOf("default", "kept", "slotted", "gone").forEach { FileFixtures.write(File(person(it), "x.bin"), "a") }
        store.startupSweep(setOf("kept"), { it == "slotted" }, 0L)
        assertEquals(listOf("default", "kept", "slotted"), FileFixtures.files(dirs.attachments))
    }

    @Test
    fun startupSweepWipesNoPeopleWhenTheRegistryCouldNotBeRead() {
        listOf("default", "anna").forEach { FileFixtures.write(File(person(it), "x.bin"), "a") }
        FileFixtures.write(File(dirs.view, "x.pdf"), "plain")
        store.startupSweep(null, { false }, 0L)
        assertEquals(listOf("anna", "default"), FileFixtures.files(dirs.attachments))
        assertFalse(dirs.view.exists())
    }
}
