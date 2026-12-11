package com.pirlruc.medsilo.data.ocr

import android.graphics.Bitmap
import com.pirlruc.medsilo.domain.lab.parse.OcrLine
import com.pirlruc.medsilo.domain.lab.parse.OcrPage
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine

/** One bitmap handed to a fake session. */
internal class Handoff(val bitmap: Bitmap, val rotationDegrees: Int, val onRecycled: () -> Unit) {
    var continuation: CancellableContinuation<OcrPage?>? = null
    var recycles = 0
    var released = 0
}

/** A fake recogniser. In manual mode a result is delivered only when the test calls [FakeSession.complete]. */
internal class FakeRecognizer(var manual: Boolean = false, var pageOf: (Int) -> OcrPage? = { synthetic(listOf("Glicose 95 mg/dL 70 - 110")) }) : TextRecognizerPort {
    val sessions = mutableListOf<FakeSession>()

    override fun open(): RecognizerSession = FakeSession(this).also { sessions += it }

    companion object {
        fun synthetic(lines: List<String>) = OcrPage(100, 100, lines.map { OcrLine(it) })
    }
}

internal class FakeSession(private val owner: FakeRecognizer) : RecognizerSession {
    val handoffs = mutableListOf<Handoff>()
    var closed = 0

    override suspend fun recognize(bitmap: Bitmap, rotationDegrees: Int, onRecycled: () -> Unit): OcrPage? {
        val handoff = Handoff(bitmap, rotationDegrees, onRecycled).also { handoffs += it }
        val index = handoffs.size - 1
        if (!owner.manual) {
            finish(handoff)
            return owner.pageOf(index)
        }
        return suspendCancellableCoroutine { cont -> handoff.continuation = cont }
    }

    /** What the real adapter does on completion: recycle once, release once, then resume (ignored when cancelled). */
    fun complete(index: Int, page: OcrPage?) {
        val handoff = handoffs[index]
        finish(handoff)
        handoff.continuation?.resume(page)
    }

    private fun finish(handoff: Handoff) {
        handoff.recycles += 1
        handoff.bitmap.recycle()
        handoff.released += 1
        handoff.onRecycled()
    }

    override fun close() {
        closed += 1
    }
}

/** A PNG whose header claims 20000 by 20000 pixels. Only the header is real; nothing decodes it. */
internal fun hugePngHeader(): ByteArray {
    fun chunk(type: String, body: ByteArray): ByteArray {
        val crc = java.util.zip.CRC32().apply {
            update(type.toByteArray())
            update(body)
        }.value
        val out = java.io.ByteArrayOutputStream()
        java.io.DataOutputStream(out).apply {
            writeInt(body.size)
            write(type.toByteArray())
            write(body)
            writeInt(crc.toInt())
        }
        return out.toByteArray()
    }
    val header = java.io.ByteArrayOutputStream().also {
        java.io.DataOutputStream(it).apply {
            writeInt(20_000)
            writeInt(20_000)
            write(byteArrayOf(8, 6, 0, 0, 0))
        }
    }.toByteArray()
    val signature = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10)
    return signature + chunk("IHDR", header) + chunk("IDAT", byteArrayOf(0, 0)) + chunk("IEND", ByteArray(0))
}

internal fun syntheticJpeg(width: Int = 60, height: Int = 40): ByteArray {
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF3366AA.toInt()) }
    return java.io.ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
}

/** [jpeg] with an EXIF APP1 segment that sets the orientation tag to [orientation] (6 = rotate 90 clockwise). */
internal fun withExifOrientation(jpeg: ByteArray, orientation: Int): ByteArray {
    val tiff = byteArrayOf(
        'M'.code.toByte(), 'M'.code.toByte(), 0, 0x2A, 0, 0, 0, 8,
        0, 1,
        0x01, 0x12, 0, 3, 0, 0, 0, 1, 0, orientation.toByte(), 0, 0,
        0, 0, 0, 0,
    )
    val payload = "Exif".toByteArray() + byteArrayOf(0, 0) + tiff
    val length = payload.size + 2
    val segment = byteArrayOf(0xFF.toByte(), 0xE1.toByte(), (length shr 8).toByte(), length.toByte()) + payload
    return jpeg.copyOfRange(0, 2) + segment + jpeg.copyOfRange(2, jpeg.size)
}
