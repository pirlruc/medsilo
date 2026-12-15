package com.pirlruc.medsilo

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.pirlruc.medsilo.data.security.CredentialKeys
import com.pirlruc.medsilo.data.security.FakeAndroidKeyStore
import com.pirlruc.medsilo.data.security.StorageSync
import java.io.File
import org.junit.After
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
}
