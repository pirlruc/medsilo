package com.pirlruc.medsilo.data.security

import android.app.Application
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class FileSyncTest {
    @get:Rule
    val folder = TemporaryFolder()

    private class Recorder(val fileOk: Boolean = true, val directoryOk: Boolean = true) : StorageSync {
        val calls = mutableListOf<String>()

        override fun file(file: File): Boolean = fileOk.also { calls += "file:${file.name}" }

        override fun directory(directory: File): Boolean = directoryOk.also { calls += "dir:${directory.name}" }
    }

    @Test
    fun theFileIsSyncedBeforeItsDirectory() {
        val dir = folder.newFolder("shared_prefs")
        val recorder = Recorder()
        assertTrue(PrefsFileSync(dir, "creds", recorder).sync())
        org.junit.Assert.assertEquals(listOf("file:creds.xml", "dir:shared_prefs"), recorder.calls)
    }

    @Test
    fun aFailedFileSyncSkipsTheDirectoryAndAFailedDirectoryFails() {
        val dir = folder.newFolder("p")
        val first = Recorder(fileOk = false)
        assertFalse(PrefsFileSync(dir, "creds", first).sync())
        org.junit.Assert.assertEquals(listOf("file:creds.xml"), first.calls)
        assertFalse(PrefsFileSync(dir, "creds", Recorder(directoryOk = false)).sync())
    }

    @Test
    fun theSystemSyncsAnExistingFileAndFailsOnAMissingOne() {
        val file = folder.newFile("a.xml").apply { writeText("x") }
        assertTrue(PosixSync.file(file))
        assertFalse(PosixSync.file(File(folder.root, "missing.xml")))
    }

    @Test
    fun theSystemSyncsADirectoryAndFailsOnAMissingOne() {
        assertTrue(PosixSync.directory(folder.root))
        assertFalse(PosixSync.directory(File(folder.root, "missing")))
    }

    @Test
    fun onlyADirectoryThatRefusedAsInvalidCountsAsDone() {
        val directory = folder.root
        val file = folder.newFile("b.xml")
        assertTrue(PosixSync.countsAsDone(directory, java.io.IOException("fsync failed: Invalid argument")))
        assertTrue(PosixSync.countsAsDone(directory, java.io.IOException("EINVAL (Invalid argument)")))
        // Anything else is a failure: no access, no space, an I/O error, no message.
        assertFalse(PosixSync.countsAsDone(directory, java.io.IOException("Permission denied")))
        assertFalse(PosixSync.countsAsDone(directory, java.io.IOException("No space left on device")))
        assertFalse(PosixSync.countsAsDone(directory, java.io.IOException()))
        assertFalse(PosixSync.countsAsDone(directory, java.nio.file.NoSuchFileException("gone")))
        // A file that refuses with the same words is still a failure, and so is a path that is not there.
        assertFalse(PosixSync.countsAsDone(file, java.io.IOException("Invalid argument")))
        assertFalse(PosixSync.countsAsDone(File(directory, "missing"), java.io.IOException("Invalid argument")))
    }
}
