package com.pirlruc.medsilo.ui.records

import android.app.Application
import android.os.ParcelFileDescriptor
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.pirlruc.medsilo.AppContainer
import com.pirlruc.medsilo.data.AttachResult
import com.pirlruc.medsilo.data.RecordRepository
import com.pirlruc.medsilo.data.SaveResult
import com.pirlruc.medsilo.data.Vault
import com.pirlruc.medsilo.data.files.AttachmentStore
import com.pirlruc.medsilo.data.files.DecryptedPdf
import com.pirlruc.medsilo.data.files.FileFixtures
import com.pirlruc.medsilo.data.files.PdfRendererPages
import com.pirlruc.medsilo.data.files.SampledDecoder
import com.pirlruc.medsilo.data.files.ThumbnailCache
import com.pirlruc.medsilo.data.local.MedsiloDatabase
import com.pirlruc.medsilo.domain.record.MediaType
import com.pirlruc.medsilo.domain.record.RecordDraft
import com.pirlruc.medsilo.domain.record.RecordQuery
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], application = Application::class)
class RecordsFilesTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val context get() = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun sampleSizeIsThePowerOfTwoThatKeepsTheImageNearTheTarget() {
        assertEquals(1, SampledDecoder.sampleSize(100, 100, 256))
        assertEquals(1, SampledDecoder.sampleSize(511, 300, 256))
        assertEquals(2, SampledDecoder.sampleSize(512, 300, 256))
        assertEquals(2, SampledDecoder.sampleSize(300, 512, 256))
        assertEquals(16, SampledDecoder.sampleSize(4096, 4096, 256))
    }

    @Test
    fun decodeSamplesDownAndFailsQuietly() {
        val png = syntheticPng(1200, 800)
        val bitmap = checkNotNull(SampledDecoder.decode({ png.inputStream() }, 256))
        assertEquals(300 to 200, bitmap.width to bitmap.height)
        assertNull(SampledDecoder.decode({ null }, 256))
        assertNull(SampledDecoder.decode({ byteArrayOf(1, 2, 3).inputStream() }, 256))
        val failing = object : InputStream() {
            override fun read(): Int = throw IOException("chunk failed")

            override fun read(b: ByteArray, off: Int, len: Int): Int = throw IOException("chunk failed")
        }
        assertNull(SampledDecoder.decode({ failing }, 256))
        var opens = 0
        assertNull(SampledDecoder.decode({ if (opens++ == 0) png.inputStream() else null }, 256))
    }

    @Test
    fun thumbnailsSkipPdfsAndCacheOnlySuccesses(): Unit = runBlocking {
        val data = FakeRecordsData()
        val cache = ThumbnailCache()
        val loader = ThumbnailLoader(data, cache, Dispatchers.IO)
        assertNull(loader.load(RecordSamples.attachment("doc")))
        val image = RecordSamples.attachment("img", type = MediaType.PNG)
        assertNull(loader.load(image))
        assertNull(cache["img"])
        data.streams["img"] = syntheticPng()
        val first = loader.load(image)
        assertSame(first, cache["img"])
        assertSame(first, loader.load(image))
    }

    @Test
    @Config(shadows = [ShadowPdfRenderer::class])
    fun pdfRendererPagesRenderScaledPagesAndCloseOnce(): Unit = runBlocking {
        ShadowPdfRenderer.reset()
        val file = File(folder.root, "synthetic.pdf").apply { writeBytes(FileFixtures.pdf()) }
        val pages = checkNotNull(PdfRendererPages.open(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY), Dispatchers.IO))
        assertEquals(2, pages.pageCount)
        val page = checkNotNull(pages.render(1, 100))
        assertEquals(100 to 150, page.width to page.height)
        assertEquals(2048 to 3072, checkNotNull(pages.render(0, 10_000)).let { it.width to it.height })
        assertEquals(1, checkNotNull(pages.render(0, 0)).width)
        assertNull(pages.render(2, 100))
        assertNull(pages.render(-1, 100))
        assertEquals(3, ShadowPdfRenderer.rendered)
        pages.close()
        pages.close()
        assertEquals(1, ShadowPdfRenderer.closed)
        assertNull(pages.render(0, 100))
    }

    @Test
    @Config(shadows = [ShadowPdfRenderer::class])
    fun pdfRendererPagesCloseTheDescriptorWhenOpeningFails(): Unit = runBlocking {
        val file = File(folder.root, "synthetic.pdf").apply { writeBytes(FileFixtures.pdf()) }
        listOf(IOException("synthetic: not a PDF"), SecurityException("synthetic: password")).forEach { failure ->
            ShadowPdfRenderer.reset()
            ShadowPdfRenderer.failure = failure
            val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            assertNull(PdfRendererPages.open(descriptor, Dispatchers.IO))
            assertFalse(descriptor.fileDescriptor.valid())
        }
    }

    @Test
    fun repositoryRecordsForwardsEveryCall(): Unit = runBlocking {
        val database = Room.inMemoryDatabaseBuilder(context, MedsiloDatabase::class.java).allowMainThreadQueries().build()
        val dirs = FileFixtures.dirs(folder.root)
        val store = AttachmentStore(dirs, { FileFixtures.key }, heifAllowed = true)
        val job = SupervisorJob()
        val repository = RecordRepository(database, store, DecryptedPdf(dirs.view), "default", Vault(CoroutineScope(job + Dispatchers.IO)))
        val records: RecordsData = RepositoryRecords(repository)
        val saved = records.save(null, RecordDraft("Synthetic", RecordSamples.DAY, tags = listOf("synthetic"))) as SaveResult.Saved
        assertEquals(listOf("Synthetic"), records.observeRecords(RecordQuery()).first().map { it.title })
        assertEquals("Synthetic", records.observeRecord(saved.id).first()?.title)
        assertEquals(listOf("synthetic"), records.observeTags().first())
        val pdf = records.attach(saved.id, FileFixtures.source(FileFixtures.pdf())) as AttachResult.Added
        assertEquals(FileFixtures.pdf().size, records.openStream(pdf.attachment)!!.use { it.readBytes() }.size)
        records.openPdf(pdf.attachment)!!.close()
        assertTrue(records.removeAttachment(pdf.attachment.id))
        assertTrue(records.deleteRecord(saved.id))
        job.cancel()
        database.close()
    }

    @Test
    fun theContainerHasASessionOnlyWhileTheDatabaseIsOpen() {
        val prefs = context.getSharedPreferences("records-session", android.content.Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val container = AppContainer(context, prefs, { _, _, _ ->
            Room.inMemoryDatabaseBuilder(context, MedsiloDatabase::class.java).allowMainThreadQueries().build()
        }, credentialSync = { true })
        assertNull(container.recordsSession())
        assertTrue(container.keyring.provision("2468", "ABCD-1234-EFGH-5678"))
        container.openDatabase()
        val session = checkNotNull(container.recordsSession())
        assertSame(container.records, session.key)
        assertSame(container.thumbnails, session.thumbnails)
        assertSame(container.captureFiles, session.capture)
        container.closeDatabase()
        assertNull(container.recordsSession())
    }
}
