package com.pirlruc.medsilo.data.files

import com.pirlruc.medsilo.data.security.PosixSync
import com.pirlruc.medsilo.data.security.StorageSync
import com.pirlruc.medsilo.domain.record.MediaType
import com.pirlruc.medsilo.domain.record.file.AttachmentFormat
import com.pirlruc.medsilo.domain.record.file.AttachmentSealer
import com.pirlruc.medsilo.domain.record.file.AttachmentTooLargeException
import com.pirlruc.medsilo.domain.record.file.DecryptingInputStream
import com.pirlruc.medsilo.domain.record.file.MediaSniffer
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.PushbackInputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Where the bytes of one import come from. [size] is the declared size when the provider knows it. Never logged. */
class ImportSource(val size: Long?, val displayName: String?, val open: () -> InputStream?)

/** The file that was written. [sha256] is of the plaintext. */
class StoredFile(val id: String, val mediaType: MediaType, val plainSize: Long, val sha256: ByteArray)

/** Why an import was refused. None of these carries a name or content. */
enum class ImportFailure { LOCKED, NO_RECORD, TOO_LARGE, UNSUPPORTED_TYPE, NO_SPACE, UNREADABLE }

/** Thrown inside an import (also by the commit step) to stop it with a specific [reason]. */
class ImportRefused(val reason: ImportFailure) : IOException("Import refused.")

sealed interface ImportOutcome<out R> {
    /** [result] is whatever the commit step returned. */
    data class Imported<out R>(val file: StoredFile, val result: R) : ImportOutcome<R>

    data class Failed(val reason: ImportFailure) : ImportOutcome<Nothing>
}

/**
 * The only owner of `attachments/<personId>/`. One [Mutex] per person serializes imports, deletes,
 * and sweeps, so a sweep never sees a file whose database row is still being written.
 *
 * Blocking file work runs on the caller's dispatcher; the repository calls it from the vault scope.
 */
class AttachmentStore(
    private val dirs: StorageDirs,
    private val keyFor: (personId: String) -> ByteArray?,
    private val heifAllowed: Boolean,
    private val freeSpace: (File) -> Long = File::getUsableSpace,
    private val maxPlain: Long = AttachmentFormat.MAX_PLAIN,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val sync: StorageSync = PosixSync,
) {
    private val paths = AttachmentPaths(dirs.attachments)
    private val locks = ConcurrentHashMap<String, Mutex>()

    private fun lock(personId: String): Mutex = locks.getOrPut(personId) { Mutex() }

    /**
     * Encrypt [source] into a new attachment file, then run [commit] (the database insert) under the same lock.
     * A cancellation, an exception from [commit], or any failure leaves no file behind.
     */
    suspend fun <R> import(personId: String, source: ImportSource, commit: suspend (StoredFile) -> R): ImportOutcome<R> =
        lock(personId).withLock { importLocked(personId, source, commit) }

    private suspend fun <R> importLocked(personId: String, source: ImportSource, commit: suspend (StoredFile) -> R): ImportOutcome<R> {
        val key = keyFor(personId) ?: return ImportOutcome.Failed(ImportFailure.LOCKED)
        val dir = paths.personDir(personId)
        val created = Created(root = !paths.root().exists(), person = !dir.exists())
        dir.mkdirs()
        val id = newId()
        val part = paths.partFile(personId, id)
        val bin = paths.binFile(personId, id)
        val attempt = runCatching {
            preflight(source.size ?: maxPlain, dir)
            val stored = encrypt(key, personId, id, source, part)
            Files.move(part.toPath(), bin.toPath(), StandardCopyOption.ATOMIC_MOVE)
            syncImport(dir, created)
            ImportOutcome.Imported(stored, commit(stored))
        }
        key.fill(0)
        attempt.onFailure {
            part.delete()
            bin.delete()
        }
        return attempt.getOrElse { failure ->
            when (failure) {
                is ImportRefused -> ImportOutcome.Failed(failure.reason)
                is AttachmentTooLargeException -> ImportOutcome.Failed(ImportFailure.TOO_LARGE)
                is IOException -> ImportOutcome.Failed(ImportFailure.UNREADABLE)
                else -> throw failure
            }
        }
    }

    private class Created(val root: Boolean, val person: Boolean)

    /** The rename and any new directory entry must be on storage before the row that points at the file is written. */
    private fun syncImport(dir: File, created: Created) {
        val root = paths.root()
        val done = sync.directory(dir) &&
            (!created.person || sync.directory(root)) &&
            (!created.root || root.parentFile?.let(sync::directory) != false)
        if (!done) throw IOException("Attachment folder could not be synced.")
    }

    /** Refuse before reading anything: over the limit by declaration, or not enough room for plaintext and ciphertext. */
    private fun preflight(declared: Long, dir: File) {
        if (declared > maxPlain) throw ImportRefused(ImportFailure.TOO_LARGE)
        if (freeSpace(dir) < 2 * declared + FREE_SLACK) throw ImportRefused(ImportFailure.NO_SPACE)
    }

    private suspend fun encrypt(key: ByteArray, personId: String, id: String, source: ImportSource, part: File): StoredFile {
        val context = currentCoroutineContext()
        val raw = source.open() ?: throw ImportRefused(ImportFailure.UNREADABLE)
        raw.use { stream ->
            val input = PushbackInputStream(stream, MediaSniffer.HEAD_BYTES)
            val type = MediaSniffer.peek(input, heifAllowed) ?: throw ImportRefused(ImportFailure.UNSUPPORTED_TYPE)
            FileOutputStream(part).use { file ->
                val out = BufferedOutputStream(file)
                val result = AttachmentSealer.seal(key, personId, id, input, out, maxPlain, onChunk = { context.ensureActive() })
                out.flush()
                file.fd.sync()
                return StoredFile(id, type, result.plainSize, result.sha256)
            }
        }
    }

    /**
     * A plaintext stream over attachment [attachmentId], or null when locked, missing, or not valid for this person.
     * The person's key copy is zeroed as soon as the file key is derived. The caller closes the stream.
     */
    fun open(personId: String, attachmentId: String, plainSize: Long, onChunk: () -> Unit = {}): InputStream? {
        val key = keyFor(personId) ?: return null
        try {
            val file = paths.binFile(personId, attachmentId)
            return DecryptingInputStream.open(
                key,
                personId,
                attachmentId,
                BufferedInputStream(FileInputStream(file)),
                file.length(),
                plainSize,
                onChunk,
            )
        } catch (_: IOException) {
            return null
        } finally {
            key.fill(0)
        }
    }

    /** Delete the files of [ids]. Missing files are fine, so a retry is safe. */
    suspend fun delete(personId: String, ids: Collection<String>) {
        lock(personId).withLock { ids.forEach { paths.binFile(personId, it).delete() } }
    }

    /**
     * After unlock: delete half-written `.part` files and `.bin` files no row refers to. Runs under the person's
     * lock, so an import that is committing finishes first and its file is never taken for an orphan.
     * [knownIds] is read inside the lock for the same reason.
     */
    suspend fun sweep(personId: String, knownIds: suspend () -> Set<String>) {
        lock(personId).withLock {
            val known = knownIds()
            paths.personDir(personId).listFiles().orEmpty().forEach { file ->
                val orphan = file.name.endsWith(AttachmentPaths.PART) || file.name.removeSuffix(AttachmentPaths.BIN) !in known
                if (orphan) file.delete()
            }
        }
    }

    /**
     * No key needed. Drops stale camera temps and every decrypted PDF. Also drops a person's ciphertext, but only
     * when [registeredIds] is non-null (the registry was read successfully), the person is not in it, is not the
     * owner, and [hasKeySlot] says no key slot remains. Ciphertext whose key slot still exists is always kept.
     */
    fun startupSweep(registeredIds: Set<String>?, hasKeySlot: (String) -> Boolean, nowMs: Long) {
        if (registeredIds != null) {
            val orphans = dirs.attachments.listFiles().orEmpty()
                .filter { PersonLeftovers.removable(it.name, registeredIds, hasKeySlot) }
            orphans.forEach { it.deleteRecursively() }
            // Best effort: the sweep runs again at the next start.
            if (orphans.isNotEmpty()) sync.directory(dirs.attachments)
        }
        dirs.capture.listFiles().orEmpty().filter { nowMs - it.lastModified() > CAPTURE_MAX_AGE_MS }.forEach { it.delete() }
        dirs.view.deleteRecursively()
    }

    /**
     * Remove everything stored for [personId]. Call only when nothing can be writing for that person. True only when the
     * directory is gone and the removals are on storage: its contents are deleted, the directory is synced and removed,
     * then the attachments root is synced. A repeat after a failed sync syncs again.
     */
    fun wipe(personId: String): Boolean {
        val dir = paths.personDir(personId)
        val root = paths.root()
        if (dir.exists()) {
            dir.listFiles().orEmpty().forEach { it.deleteRecursively() }
            if (!sync.directory(dir) || !(dir.delete() || !dir.exists())) return false
        }
        return !root.exists() || sync.directory(root)
    }

    /** True when [personId] has a directory, empty or not. Used to prove a new id is free. */
    fun hasDirectory(personId: String): Boolean = paths.personDir(personId).exists()

    /** True when [personId]'s directory holds a ciphertext file. */
    fun hasCiphertext(personId: String): Boolean =
        paths.personDir(personId).listFiles().orEmpty().any { it.name.endsWith(AttachmentPaths.BIN) }

    /** True when any person's directory holds a ciphertext file. */
    fun hasAnyCiphertext(): Boolean = dirs.attachments.listFiles().orEmpty().any { dir ->
        dir.isDirectory && dir.listFiles().orEmpty().any { it.name.endsWith(AttachmentPaths.BIN) }
    }

    private companion object {
        const val FREE_SLACK: Long = 10L * 1024 * 1024
        const val CAPTURE_MAX_AGE_MS: Long = 15L * 60 * 1000
    }
}
