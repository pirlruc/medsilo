package com.pirlruc.medsilo.data.csv

import android.app.Application
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ContentResolverCsvFileReaderTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val uri = Uri.parse("content://test.csv/file")
    private val reader = ContentResolverCsvFileReader(context.contentResolver)

    private fun serve(bytes: ByteArray) = shadowOf(context.contentResolver).registerInputStream(uri, ByteArrayInputStream(bytes))

    @Test
    fun readsUtf8Text() = runTest {
        serve("a;b\n1;2\n".toByteArray())
        assertEquals(CsvFileResult.Text("a;b\n1;2\n"), reader.read(uri))
    }

    @Test
    fun dropsAUtf8Mark() = runTest {
        serve(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "x".toByteArray())
        assertEquals(CsvFileResult.Text("x"), reader.read(uri))
    }

    @Test
    fun decodesUtf16ByMark() = runTest {
        serve(byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "é;1".toByteArray(Charsets.UTF_16LE))
        assertEquals(CsvFileResult.Text("é;1"), reader.read(uri))
        serve(byteArrayOf(0xFE.toByte(), 0xFF.toByte()) + "é;2".toByteArray(Charsets.UTF_16BE))
        assertEquals(CsvFileResult.Text("é;2"), reader.read(uri))
    }

    @Test
    fun invalidUtf8IsReplacedNotRejected() = runTest {
        serve(byteArrayOf(0x61, 0xC3.toByte(), 0x28))
        val text = (reader.read(uri) as CsvFileResult.Text).text
        assertTrue(text.startsWith("a") && text.contains('�'))
    }

    @Test
    fun theCapIsInclusiveAndOneMoreByteIsTooLarge() = runTest {
        serve(ByteArray(100) { 'x'.code.toByte() })
        assertTrue(reader.read(uri, maxBytes = 100) is CsvFileResult.Text)
        serve(ByteArray(101) { 'x'.code.toByte() })
        assertEquals(CsvFileResult.TooLarge, reader.read(uri, maxBytes = 100))
    }

    @Test
    fun readsAcrossChunks() = runTest {
        val bytes = ByteArray(200_000) { 'y'.code.toByte() }
        serve(bytes)
        assertEquals(200_000, (reader.read(uri) as CsvFileResult.Text).text.length)
    }

    @Test
    fun aMissingStreamIsUnreadable() = runTest {
        assertEquals(CsvFileResult.Unreadable, reader.read(Uri.parse("content://nobody/none")))
    }

    @Test
    fun aFailingStreamIsUnreadable() = runTest {
        shadowOf(context.contentResolver).registerInputStream(
            uri,
            object : InputStream() {
                override fun read(): Int = throw IOException("provider")

                override fun read(b: ByteArray, off: Int, len: Int): Int = throw IOException("provider")
            },
        )
        assertEquals(CsvFileResult.Unreadable, reader.read(uri))
    }

    @Test
    fun aCancelledReadStops() {
        serve(ByteArray(10))
        val result = runCatching { runBlocking { kotlinx.coroutines.withTimeout(0) { reader.read(uri) } } }
        assertTrue(result.exceptionOrNull() is CancellationException)
    }
}
