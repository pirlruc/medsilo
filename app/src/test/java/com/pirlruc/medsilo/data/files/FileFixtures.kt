package com.pirlruc.medsilo.data.files

import java.io.File
import java.io.InputStream
import java.util.Random

/** Synthetic file bytes. Nothing here resembles a real document. */
internal object FileFixtures {
    val key: ByteArray get() = ByteArray(32) { (it + 3).toByte() }

    fun pdf(size: Int = 2000): ByteArray = "%PDF-1.4\n%synthetic\n".toByteArray() + ByteArray(size).also { Random(5).nextBytes(it) }

    fun jpeg(size: Int = 2000): ByteArray = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + ByteArray(size).also { Random(6).nextBytes(it) }

    fun source(bytes: ByteArray, displayName: String? = null, declared: Boolean = true): ImportSource = ImportSource(if (declared) bytes.size.toLong() else null, displayName) { bytes.inputStream() }

    fun dirs(root: File): StorageDirs = StorageDirs(File(root, "attachments"), File(root, "view"), File(root, "capture"), File(root, "export"))

    fun write(file: File, text: String) {
        file.parentFile?.mkdirs()
        file.writeText(text)
    }

    fun files(dir: File): List<String> = dir.listFiles().orEmpty().map { it.name }.sorted()

    /** Reads normally but runs [onRead] before each read, e.g. to cancel a job half-way. */
    class Hooked(private val inner: InputStream, private val onRead: () -> Unit) : InputStream() {
        override fun read(): Int = inner.read()

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            onRead()
            return inner.read(b, off, minOf(len, CHUNK))
        }

        private companion object {
            const val CHUNK = 65_536
        }
    }
}
