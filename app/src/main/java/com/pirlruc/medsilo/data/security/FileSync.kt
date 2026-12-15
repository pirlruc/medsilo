package com.pirlruc.medsilo.data.security

import java.io.File
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption

/** Forces one file, or one directory entry list, to storage. */
internal interface StorageSync {
    fun file(file: File): Boolean

    fun directory(directory: File): Boolean
}

/**
 * fsync through a read-only channel, which also works on a directory. A directory that refuses fsync with EINVAL has nothing
 * to flush and counts as done. Any other failure is a failure.
 */
internal object PosixSync : StorageSync {
    override fun file(file: File): Boolean = force(file)

    override fun directory(directory: File): Boolean = force(directory)

    private fun force(path: File): Boolean = try {
        FileChannel.open(path.toPath(), StandardOpenOption.READ).use { it.force(true) }
        true
    } catch (error: IOException) {
        countsAsDone(path, error)
    }

    /** True only for a directory that refused fsync as an invalid argument. A missing, unreadable or failing path is a failure. */
    internal fun countsAsDone(path: File, error: IOException): Boolean = path.isDirectory && refusedAsInvalid(error)

    private fun refusedAsInvalid(error: IOException): Boolean = error.message.orEmpty().let { "EINVAL" in it || "Invalid argument" in it }
}

/** The sync of one preferences file: the file, then the directory that holds it, so a rename or a removed backup survives power loss. */
internal class PrefsFileSync(private val directory: File, name: String, private val storage: StorageSync = PosixSync) {
    private val file = File(directory, "$name.xml")

    fun sync(): Boolean = storage.file(file) && storage.directory(directory)
}
