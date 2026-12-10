package com.pirlruc.medsilo.data.files

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayInputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

class FakeOpenableProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?, sortOrder: String?): Cursor? {
        val row = rows[uri.lastPathSegment] ?: return null
        if (row.isEmpty()) return MatrixCursor(arrayOf("_display_name", "_size"))
        if (row[0] == "boom") throw SecurityException("no access")
        return MatrixCursor(arrayOf("_display_name", "_size")).apply { addRow(row) }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val file = files[uri.lastPathSegment] ?: throw FileNotFoundException("no file")
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?): Int = 0

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?): Int = 0

    companion object {
        val rows = mutableMapOf<String, Array<Any?>>()
        val files = mutableMapOf<String, java.io.File>()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class ImportHelpersTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val context get() = ApplicationProvider.getApplicationContext<Application>()
    private val authority = "test.openable"

    private fun uri(name: String): Uri = Uri.parse("content://$authority/$name")

    private fun importer(): ContentImporter {
        Robolectric.setupContentProvider(FakeOpenableProvider::class.java, authority)
        return ContentImporter(context.contentResolver)
    }

    @Test
    fun pickerResultsExposeSizeAndATidiedName() {
        FakeOpenableProvider.rows["a"] = arrayOf("  rep\u0007ort.pdf ", 1234L)
        val bytes = FileFixtures.pdf()
        FakeOpenableProvider.files["a"] = java.io.File(folder.root, "a.pdf").apply { writeBytes(bytes) }
        val source = importer().fromUri(uri("a"))
        assertEquals("report.pdf", source.displayName)
        assertEquals(1234L, source.size)
        assertArrayEquals(bytes, source.open()!!.use { it.readBytes() })
    }

    @Test
    fun missingColumnsEmptyCursorsAndFailuresDegradeToUnknown() {
        val importer = importer()
        FakeOpenableProvider.rows["nulls"] = arrayOf(null, null)
        FakeOpenableProvider.rows["empty"] = emptyArray()
        FakeOpenableProvider.rows["boom"] = arrayOf("boom", 1L)
        FakeOpenableProvider.rows["blank"] = arrayOf("\u0007  ", 5L)
        FakeOpenableProvider.rows["long"] = arrayOf("n".repeat(300), 5L)
        listOf("nulls", "empty", "boom", "none", "blank").forEach {
            val source = importer.fromUri(uri(it))
            assertNull(it, source.displayName)
            assertTrue(it, source.size == null || it == "blank")
            assertNull(it, source.open())
        }
        assertEquals(120, importer.fromUri(uri("long")).displayName?.length)
    }

    @Test
    fun captureTargetsAreFileProviderUrisThatFinishRevokesAndDeletes() {
        val captures = CaptureFiles(context, java.io.File(context.cacheDir, "capture"))
        val target = captures.newTarget()
        assertTrue(target.file.isFile)
        assertEquals("content", target.uri.scheme)
        assertEquals("com.pirlruc.medsilo.captures", target.uri.authority)
        val empty = captures.source(target)
        assertEquals(0L, empty.size)
        target.file.writeBytes(FileFixtures.jpeg())
        val source = captures.source(target)
        assertNull(source.displayName)
        assertArrayEquals(FileFixtures.jpeg(), source.open()!!.use { it.readBytes() })
        captures.finish(target)
        assertFalse(target.file.exists())
        assertNull(captures.source(target).open())
    }

    @Test
    fun aDecryptedPdfIsReadableThroughItsDescriptorAndLeavesNoFile() {
        val view = java.io.File(folder.root, "view")
        val pdf = DecryptedPdf(view) { "scratch" }
        val bytes = FileFixtures.pdf()
        val fd = checkNotNull(pdf.open(ByteArrayInputStream(bytes)))
        assertEquals(emptyList<String>(), FileFixtures.files(view))
        java.io.FileInputStream(fd.fileDescriptor).use { assertArrayEquals(bytes, it.readBytes()) }
        fd.close()
        val broken = object : InputStream() {
            override fun read(): Int = throw IOException("chunk failed")
        }
        assertNull(pdf.open(broken))
        assertEquals(emptyList<String>(), FileFixtures.files(view))
    }

    @Test
    fun thumbnailsLiveInMemoryUntilCleared() {
        val cache = ThumbnailCache(1_000_000)
        val bitmap = Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888)
        assertNull(cache["a"])
        cache["a"] = bitmap
        assertSame(bitmap, cache["a"])
        cache.clear()
        assertNull(cache["a"])
        assertNotNull(ThumbnailCache())
    }
}
