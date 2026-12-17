package com.pirlruc.medsilo.export

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat
import androidx.test.core.app.ApplicationProvider
import com.pirlruc.medsilo.ui.records.resetFileProviderRoots
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class ShareSheetTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var export: ExportFiles.Export

    @Before
    fun setUp() = runTest {
        resetFileProviderRoots()
        File(context.cacheDir, "export").deleteRecursively()
        export = ExportFiles(context, File(context.cacheDir, "export")).write(ExportName.EVENT, "x".toByteArray(), backgroundScope)
    }

    @After
    fun tearDown() {
        // FileProvider caches its roots statically; leave none behind for tests that make their own capture URIs.
        resetFileProviderRoots()
    }

    @Test
    fun theChooserWrapsASendOfTheStreamWithAClipAndAOneOffReadGrantAndNoText() {
        val chooser = ShareSheet.chooser(context, export, "Share it")
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        assertEquals("Share it", chooser.getCharSequenceExtra(Intent.EXTRA_TITLE).toString())
        val send = IntentCompat.getParcelableExtra(chooser, Intent.EXTRA_INTENT, Intent::class.java)!!
        assertEquals(Intent.ACTION_SEND, send.action)
        assertEquals("text/calendar", send.type)
        assertEquals(export.uri, IntentCompat.getParcelableExtra(send, Intent.EXTRA_STREAM, Uri::class.java))
        assertEquals(export.uri, send.clipData!!.getItemAt(0).uri)
        assertEquals(ShareSheet.CLIP_LABEL, send.clipData!!.description.label.toString())
        assertTrue(send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertEquals(0, send.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        listOf(Intent.EXTRA_TEXT, Intent.EXTRA_SUBJECT, Intent.EXTRA_TITLE, Intent.EXTRA_EMAIL).forEach { assertFalse(it, send.hasExtra(it)) }
        assertEquals(setOf(Intent.EXTRA_STREAM), send.extras!!.keySet())
        // The chooser carries the same clip and grant, as the system copies them from the target.
        assertEquals(export.uri, chooser.clipData!!.getItemAt(0).uri)
        assertTrue(chooser.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
    }

    @Test
    fun sendMarksExternalUiAndLaunchesTheChooser() {
        val calls = mutableListOf<String>()
        var launched: Intent? = null
        ShareSheet.send(context, export, "T", { calls += "external:$it" }, { launched = it }) { calls += "none" }
        assertEquals(listOf("external:true"), calls)
        assertEquals(Intent.ACTION_CHOOSER, launched!!.action)
    }

    @Test
    fun whenNoAppCanHandleItExternalUiIsClearedAndTheFallbackRuns() {
        val calls = mutableListOf<String>()
        ShareSheet.send(context, export, "T", { calls += "external:$it" }, { throw ActivityNotFoundException("synthetic") }) { calls += "none" }
        assertEquals(listOf("external:true", "external:false", "none"), calls)
    }
}
