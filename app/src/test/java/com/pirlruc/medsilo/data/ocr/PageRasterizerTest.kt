package com.pirlruc.medsilo.data.ocr

import android.app.Application
import android.graphics.Color
import android.os.ParcelFileDescriptor
import com.pirlruc.medsilo.data.files.PdfRendererPages
import com.pirlruc.medsilo.domain.record.MediaType
import com.pirlruc.medsilo.ui.records.FakeRecordsData
import com.pirlruc.medsilo.ui.records.RecordSamples
import com.pirlruc.medsilo.ui.records.ShadowPdfRenderer
import com.pirlruc.medsilo.ui.records.syntheticPng
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
@Config(sdk = [28], application = Application::class, shadows = [ShadowPdfRenderer::class])
class PageRasterizerTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val data = FakeRecordsData()
    private val rasterizer = PageRasterizer(data, Dispatchers.IO) { PdfRendererPages.open(it, Dispatchers.IO) }

    private fun descriptor(): ParcelFileDescriptor = ParcelFileDescriptor.open(File(folder.root, "synthetic.pdf").apply { writeText("x") }, ParcelFileDescriptor.MODE_READ_ONLY)

    private fun opened(info: com.pirlruc.medsilo.domain.record.AttachmentInfo): RasterSource = (runBlocking { rasterizer.open(info) } as RasterOpen.Ready).source

    @Test
    fun aPdfPageIsRenderedByItsLongSideOnWhite() {
        ShadowPdfRenderer.reset()
        data.pdf = ::descriptor
        val source = opened(RecordSamples.attachment("doc"))
        assertEquals(2, source.pageCount)
        val page = checkNotNull(runBlocking { source.page(1) })
        assertEquals(1600 to 2400, page.bitmap.width to page.bitmap.height)
        assertEquals(0, page.rotationDegrees)
        assertEquals(Color.WHITE, page.bitmap.getPixel(0, 0))
        assertEquals(Color.WHITE, page.bitmap.getPixel(1599, 2399))
        runBlocking { source.close() }
        assertEquals(1, ShadowPdfRenderer.closed)
    }

    @Test
    fun longSidesAreClampedAndBadIndexesAreNull() = runBlocking {
        ShadowPdfRenderer.reset()
        val pages = checkNotNull(PdfRendererPages.open(descriptor(), Dispatchers.IO))
        val big = checkNotNull(pages.renderLongSide(0, 100_000))
        assertEquals(1706 to 2560, big.width to big.height)
        val tiny = checkNotNull(pages.renderLongSide(0, 0))
        assertEquals(1 to 1, tiny.width to tiny.height)
        assertNull(pages.renderLongSide(2, 2400))
        assertNull(pages.renderLongSide(-1, 2400))
        pages.close()
        assertNull(pages.renderLongSide(0, 2400))
        assertEquals(1, ShadowPdfRenderer.closed)
    }

    @Test
    fun aPdfWithoutPagesOrThatCannotBeOpenedIsUnreadableAndClosed() {
        ShadowPdfRenderer.reset()
        ShadowPdfRenderer.pages = 0
        data.pdf = ::descriptor
        assertEquals(RasterOpen.Unreadable, runBlocking { rasterizer.open(RecordSamples.attachment("doc")) })
        assertEquals(1, ShadowPdfRenderer.closed)
        ShadowPdfRenderer.reset()
        data.pdf = { null }
        assertEquals(RasterOpen.Unreadable, runBlocking { rasterizer.open(RecordSamples.attachment("doc")) })
        ShadowPdfRenderer.failure = java.io.IOException("synthetic: not a PDF")
        data.pdf = ::descriptor
        assertEquals(RasterOpen.Unreadable, runBlocking { rasterizer.open(RecordSamples.attachment("doc")) })
    }

    @Test
    fun anImageIsDecodedWithBothSidesUnderTheCeiling() {
        val info = RecordSamples.attachment("img", type = MediaType.PNG)
        data.streams["img"] = syntheticPng(5_000, 3_000)
        val source = opened(info)
        assertEquals(1, source.pageCount)
        val page = checkNotNull(runBlocking { source.page(0) })
        assertEquals(2_500 to 1_500, page.bitmap.width to page.bitmap.height)
        assertEquals(0, page.rotationDegrees)
        runBlocking { source.close() }
        data.streams["img"] = syntheticPng(2_000, 1_500)
        val small = checkNotNull(runBlocking { opened(info).page(0) })
        assertEquals(2_000 to 1_500, small.bitmap.width to small.bitmap.height)
    }

    @Test
    fun aBombOrAnUnknownFileIsRefused() {
        val info = RecordSamples.attachment("img", type = MediaType.PNG)
        data.streams["img"] = hugePngHeader()
        assertEquals(RasterOpen.TooLarge, runBlocking { rasterizer.open(info) })
        data.streams["img"] = byteArrayOf(9, 9, 9)
        assertEquals(RasterOpen.Unreadable, runBlocking { rasterizer.open(info) })
        data.streams.clear()
        assertEquals(RasterOpen.Unreadable, runBlocking { rasterizer.open(info) })
    }

    @Test
    fun anUndecodableBodyGivesNoPage() {
        val info = RecordSamples.attachment("img", type = MediaType.PNG)
        data.streams["img"] = syntheticPng(40, 40)
        val source = opened(info)
        data.streams["img"] = byteArrayOf(9, 9, 9)
        assertNull(runBlocking { source.page(0) })
    }

    @Test
    fun theSamplingRulesAreHardCeilings() {
        assertEquals(1, com.pirlruc.medsilo.data.files.SampledDecoder.sampleSizeAtMost(2_560, 2_560, 2_560))
        assertEquals(2, com.pirlruc.medsilo.data.files.SampledDecoder.sampleSizeAtMost(2_561, 100, 2_560))
        assertEquals(2, com.pirlruc.medsilo.data.files.SampledDecoder.sampleSizeAtMost(4_000, 3_000, 2_560))
        assertEquals(4, com.pirlruc.medsilo.data.files.SampledDecoder.sampleSizeAtMost(5_121, 10, 2_560))
        assertTrue(PageRasterizer.MAX_PIXELS > 12_000_000L)
    }
}
