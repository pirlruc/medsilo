package com.pirlruc.medsilo

import android.app.Application
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.pirlruc.medsilo.data.security.CredentialKeys
import com.pirlruc.medsilo.data.security.FakeAndroidKeyStore
import com.pirlruc.medsilo.data.security.StorageSync
import java.io.File
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The container the app really builds (Keystore preferences, production sync wiring), with only the storage sync recorded. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class ProductionWiringTest {
    private class Recorder(private val ok: Boolean = true) : StorageSync {
        val files = mutableListOf<File>()
        val directories = mutableListOf<File>()

        override fun file(file: File): Boolean {
            files += file
            return ok
        }

        override fun directory(directory: File): Boolean {
            directories += directory
            return ok
        }
    }

    private val application: Application get() = ApplicationProvider.getApplicationContext()
    private val credentials get() = File(File(application.dataDir, "shared_prefs"), "${CredentialKeys.FILE}.xml")

    @Before
    fun install() = FakeAndroidKeyStore.install()

    @After
    fun uninstall() = FakeAndroidKeyStore.uninstall()

    @Test
    fun setupForcesTheRealCredentialsFileAndItsDirectoryToStorage() {
        val recorder = Recorder()
        val container = AppContainer(application, recorder)
        assertTrue(container.keyring.provision("1234", "ABCD-1234-EFGH-5678"))
        assertTrue("setup wrote the credentials file", credentials.isFile)
        assertEquals(listOf(credentials), recorder.files)
        assertEquals(listOf(credentials.parentFile), recorder.directories)
    }

    @Test
    fun aFailedStorageSyncFailsSetupAndLeavesTheAppNotSetUp() {
        val container = AppContainer(application, Recorder(ok = false))
        assertFalse(container.keyring.provision("1234", "ABCD-1234-EFGH-5678"))
        assertFalse(container.keyring.isProvisioned())
    }

    @Test
    fun theDefaultConstructorUsesTheSystemSyncOnAnExistingFile() {
        val container = AppContainer(application)
        assertTrue(container.keyring.provision("1234", "ABCD-1234-EFGH-5678"))
        assertTrue(container.keyring.isProvisioned())
    }

    @Test
    fun theProductionBuilderRefusesToCreateTablesOverAttachmentsAndChangesNothing() {
        val file = application.getDatabasePath("medsilo-0123456789abcdef.db").also { checkNotNull(it.parentFile).mkdirs() }
        android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(file, null).use { it.execSQL("PRAGMA user_version = 0") }
        val bin = File(application.noBackupFilesDir, "attachments/0123456789abcdef/123e4567-e89b-42d3-a456-426614174000.bin")
        checkNotNull(bin.parentFile).mkdirs()
        bin.writeText("ciphertext")
        val bytes = file.readBytes()
        assertTrue("the file must hold a header", bytes.isNotEmpty())
        val guard = CreateGuard { bin.exists() }
        val database = medsiloDatabase(application, file.name, FrameworkSQLiteOpenHelperFactory(), guard)
        val outcome = runCatching { database.openHelper.writableDatabase }
        database.close()
        assertTrue("the open must throw", outcome.isFailure)
        assertTrue("the guard must have been called by Room", guard.created)
        assertArrayEquals(bytes, file.readBytes())
        assertEquals("ciphertext", bin.readText())
        assertFalse(File(file.path + "-wal").exists())
    }
}
