package com.pirlruc.medsilo.export

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.pirlruc.medsilo.runIgnoringFailure
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The only owner of `cache/export/`, where plaintext files wait for another app to read them. It writes
 * `export/<random>/<fixed name>`, revokes the URI of everything it deletes, and deletes a folder whose age is not in
 * `0..maxAge` (so a clock moved back deletes too).
 *
 * Files go: at process start and on every activity start (the container calls [sweep]), at unlock, 15 minutes after an
 * export (the timer [write] starts in the caller's session scope), before every new export, and when the session ends
 * ([wipeAll]). Nothing here reads, logs or names the content.
 *
 * [clock] and [io] are injected so tests need no sleeps; [revoke] defaults to `Context.revokeUriPermission` and
 * [deleter] to a recursive delete (it says whether the entry is gone).
 */
class ExportFiles(
    private val context: Context,
    private val dir: File,
    private val clock: () -> Long = System::currentTimeMillis,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val authority: String = "${context.packageName}.captures",
    private val random: () -> String = { UUID.randomUUID().toString() },
    private val revoke: (Uri) -> Unit = { context.revokeUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION) },
    private val deleter: (File) -> Boolean = File::deleteRecursively,
) {
    /** One written file, its content URI, and the [name] that says what it is. */
    class Export(val file: File, val uri: Uri, val name: ExportName)

    private val lock = Any()
    private var timer: Job? = null

    /**
     * Sweeps, then writes [bytes] to `export/<random>/<name>` through a `.part` file and a rename, and starts the expiry
     * timer in [timerScope] (the open session's scope) when none is running. The folder's age starts at [clock]'s time.
     * The sweep, the write and the timer run under one lock, the one [wipeAll] takes when the session ends, so a wipe can
     * not land between them. A write is refused when [timerScope] is no longer active (the session has ended), and a file
     * already written when it ends is deleted.
     * @throws IOException when the file cannot be written or the session has ended; nothing is left behind then.
     */
    fun write(name: ExportName, bytes: ByteArray, timerScope: CoroutineScope): Export = synchronized(lock) {
        delete { age -> age !in 0..MAX_AGE_MS }
        if (!timerScope.isActive) throw IOException("The session has ended.")
        val export = writeOne(name, bytes)
        if (!timerScope.isActive) {
            export.file.parentFile?.deleteRecursively()
            throw IOException("The session ended while the file was written.")
        }
        startTimer(timerScope)
        export
    }

    private fun writeOne(name: ExportName, bytes: ByteArray): Export {
        val folder = File(dir, random())
        try {
            dir.mkdirs()
            if (!folder.mkdir()) throw IOException("Could not create the export folder.")
            val part = File(folder, PART)
            part.writeBytes(bytes)
            val target = File(folder, name.fileName)
            if (!part.renameTo(target)) throw IOException("Could not name the export file.")
            // After the last change in the folder, so its modification time is the export time.
            folder.setLastModified(clock())
            return Export(target, FileProvider.getUriForFile(context, authority, target), name)
        } catch (error: IOException) {
            folder.deleteRecursively()
            throw error
        }
    }

    /** Deletes every entry whose age is not in `0..maxAge`, revoking its URI first. Returns how many went. */
    fun sweep(): Int = synchronized(lock) { delete { age -> age !in 0..MAX_AGE_MS } }

    /** Deletes every entry, whatever its age. Called when the session ends. Returns how many went. */
    fun wipeAll(): Int = synchronized(lock) { delete { true } }

    /** True while any entry is left. */
    fun hasFiles(): Boolean = dir.list().orEmpty().isNotEmpty()

    /** [sweep] on [io]; the container uses it for activity starts, so the main thread never touches the disk. */
    suspend fun sweepOnIo(): Int = withContext(io) { sweep() }

    private fun delete(shouldGo: (age: Long) -> Boolean): Int {
        val now = clock()
        var removed = 0
        dir.listFiles().orEmpty().forEach { entry ->
            if (shouldGo(now - entry.lastModified())) {
                revokeAll(entry)
                if (deleter(entry)) removed++
            }
        }
        return removed
    }

    private fun revokeAll(entry: File) {
        ExportName.entries.forEach { name ->
            runIgnoringFailure { revoke(FileProvider.getUriForFile(context, authority, File(entry, name.fileName))) }
        }
    }

    /** Called with [lock] held. */
    private fun startTimer(scope: CoroutineScope) {
        if (timer?.isActive == true) return
        timer = scope.launch(io) {
            while (true) {
                delay(nextSweepIn() ?: break)
                sweep()
            }
        }
    }

    /** Milliseconds until the oldest entry expires (never below [RETRY_MS] when one is already due), or null when none is left. */
    private fun nextSweepIn(): Long? {
        val now = clock()
        return dir.listFiles().orEmpty().map { entry ->
            val age = now - entry.lastModified()
            if (age in 0..MAX_AGE_MS) MAX_AGE_MS - age + 1 else RETRY_MS
        }.minOrNull()
    }

    companion object {
        /** A file lives at most 15 minutes. */
        val MAX_AGE_MS: Long = 15.minutes.inWholeMilliseconds

        /** The wait before trying again when an entry is due but could not be deleted. */
        const val RETRY_MS: Long = 60_000L

        private const val PART = ".part"
    }
}
