package com.pirlruc.medsilo.data.files

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.pirlruc.medsilo.AppContainer
import com.pirlruc.medsilo.data.local.MedsiloDatabase
import com.pirlruc.medsilo.data.local.RecordFtsEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [27], application = Application::class)
class LegacyApiTest {
    private val heic = byteArrayOf(0, 0, 0, 24) + "ftypheic".toByteArray() + ByteArray(20)

    @Test
    fun heifIsNotAcceptedBeforeApi28() {
        val application = ApplicationProvider.getApplicationContext<Application>()
        val prefs = com.pirlruc.medsilo.data.security.TestCredentials.prefs(application, "legacy")
        val container = AppContainer(application, prefs, { _, _, _ -> Room.inMemoryDatabaseBuilder(application, MedsiloDatabase::class.java).build() }, credentialSync = { true })
        container.keyring.provision("1234", "ABCD-1234-EFGH-5678")
        val outcome = runBlocking { container.attachmentStore.import("default", FileFixtures.source(heic)) { } }
        assertEquals(ImportOutcome.Failed(ImportFailure.UNSUPPORTED_TYPE), outcome)
        assertTrue(runBlocking { container.attachmentStore.import("default", FileFixtures.source(FileFixtures.jpeg())) { } } is ImportOutcome.Imported<*>)
    }

    @Test
    fun searchIndexRowsCompareByValue() {
        val row = RecordFtsEntity("t", null, null, null, null, null)
        assertEquals(row, row.copy())
        assertNotEquals(row, row.copy(title = "u"))
        assertEquals(row.hashCode(), row.copy().hashCode())
        assertTrue(row.toString().contains("title"))
    }
}
