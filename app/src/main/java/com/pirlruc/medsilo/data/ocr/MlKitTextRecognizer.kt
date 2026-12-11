package com.pirlruc.medsilo.data.ocr

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.pirlruc.medsilo.domain.lab.parse.OcrBox
import com.pirlruc.medsilo.domain.lab.parse.OcrLine
import com.pirlruc.medsilo.domain.lab.parse.OcrPage
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.suspendCancellableCoroutine

/** The only file that imports ML Kit. Bundled Latin model; no network. Not coverable on the JVM (native pipeline). */
class MlKitTextRecognizer : TextRecognizerPort {
    override fun open(): RecognizerSession = Session(TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS))

    private class Session(private val client: TextRecognizer) : RecognizerSession {
        override suspend fun recognize(bitmap: Bitmap, rotationDegrees: Int, onRecycled: () -> Unit): OcrPage? {
            if (!currentCoroutineContext().isActive) {
                release(bitmap, onRecycled)
                throw CancellationException()
            }
            return suspendCancellableCoroutine { cont ->
                val task = try {
                    client.process(InputImage.fromBitmap(bitmap, rotationDegrees))
                } catch (_: IllegalStateException) {
                    release(bitmap, onRecycled)
                    cont.resume(null)
                    return@suspendCancellableCoroutine
                } catch (_: IllegalArgumentException) {
                    release(bitmap, onRecycled)
                    cont.resume(null)
                    return@suspendCancellableCoroutine
                }
                task.addOnCompleteListener(DIRECT) { done ->
                    val page = done.takeIf { it.isSuccessful }?.result?.let { text ->
                        val lines = text.textBlocks.flatMap { it.lines }.map { line ->
                            OcrLine(line.text, line.boundingBox?.let { OcrBox(it.left, it.top, it.right, it.bottom) })
                        }
                        uprightPage(bitmap.width, bitmap.height, rotationDegrees, lines)
                    }
                    release(bitmap, onRecycled)
                    cont.resume(page)
                }
            }
        }

        override fun close() = client.close()

        private fun release(bitmap: Bitmap, onRecycled: () -> Unit) {
            bitmap.recycle()
            onRecycled()
        }
    }

    private companion object {
        val DIRECT = Executor { it.run() }
    }
}
