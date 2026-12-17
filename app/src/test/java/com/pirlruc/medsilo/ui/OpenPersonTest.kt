package com.pirlruc.medsilo.ui

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.pirlruc.medsilo.AppContainer
import com.pirlruc.medsilo.PersonCreation
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.data.local.MedsiloDatabase
import com.pirlruc.medsilo.domain.person.PersonRecord
import com.pirlruc.medsilo.ui.home.ContainerPeople
import com.pirlruc.medsilo.ui.home.HomeTags
import com.pirlruc.medsilo.ui.home.HomeViewModel
import com.pirlruc.medsilo.ui.lock.LockViewModel
import com.pirlruc.medsilo.ui.records.personTitle
import com.pirlruc.medsilo.ui.records.recordsSession
import com.pirlruc.medsilo.ui.theme.MedsiloTheme
import java.io.File
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The records on screen always belong to the person whose database is open, whatever an earlier snapshot said. The container
 * is the real one; only Room and the credentials file are in memory.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class OpenPersonTest {
    @get:Rule
    val compose = createComposeRule()

    private val application: Application get() = ApplicationProvider.getApplicationContext()
    private lateinit var container: AppContainer
    private lateinit var lock: LockViewModel

    private fun setUpApp() {
        val prefs = com.pirlruc.medsilo.data.security.TestCredentials.prefs(application, "open-person")
        prefs.edit().clear().commit()
        container = AppContainer(application, prefs, { _, _, _ ->
            Room.inMemoryDatabaseBuilder(application, MedsiloDatabase::class.java).allowMainThreadQueries().build()
        }, credentialSync = { true }, vaultDispatcher = Dispatchers.Unconfined)
        assertTrue(container.keyring.provision("2468", "ABCD-1234-EFGH-5678"))
        lock = LockViewModel(container.keyring, computation = Dispatchers.Unconfined, openDatabase = container::openDatabase, closeSession = container::closeDatabase)
        unlock()
    }

    private fun unlock() {
        lock.setPin("2468")
        lock.unlockWithPin()
        assertTrue(lock.state.value.unlocked)
    }

    /** Maria's database file is gone but her attachment is not: unlock must open someone else. */
    private fun loseMariasDatabase(maria: PersonRecord) {
        val dir = File(application.noBackupFilesDir, "attachments/${maria.id}")
        dir.mkdirs()
        File(dir, "123e4567-e89b-42d3-a456-426614174000.bin").writeText("x")
    }

    private fun showApp(tester: StateRestorationTester, home: HomeViewModel) {
        tester.setContent {
            MedsiloTheme {
                UnlockedApp(lock, home, { null }, { name, back, today -> OpenPersonRecords(container, name, {}, back, today) })
            }
        }
    }

    private fun recordsTitle(name: String) = application.getString(R.string.records_title, name)

    @Test
    fun anExpiredSessionAndARecreatedActivityNeverShowOwnersRecordsUnderAnotherName() {
        setUpApp()
        val maria = (container.createPerson("Maria") as PersonCreation.Created).person
        val home = HomeViewModel(ContainerPeople(container)) // kept over the recreation, as a view model is
        val tester = StateRestorationTester(compose)
        showApp(tester, home)
        compose.onNodeWithText("Maria").performClick()
        compose.onNodeWithText(recordsTitle("Maria")).assertExists()
        lock.onAppBackgrounded()
        container.closeDatabase()
        container.keyring.close()
        loseMariasDatabase(maria)
        unlock()
        assertEquals("default", container.openVault()?.personId)
        tester.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        compose.onNodeWithText(recordsTitle("Maria")).assertDoesNotExist()
        compose.onNodeWithTag(HomeTags.OPENED_INSTEAD).assertExists()
    }

    @Test
    fun anotherPersonOpenedAtAnUnlockThatKeepsTheScreenComposedIsNeverShownUnderTheOldName() {
        setUpApp()
        val maria = (container.createPerson("Maria") as PersonCreation.Created).person
        val tester = StateRestorationTester(compose)
        showApp(tester, HomeViewModel(ContainerPeople(container)))
        compose.onNodeWithText("Maria").performClick()
        compose.onNodeWithText(recordsTitle("Maria")).assertExists()
        // Back in the foreground the same screen is still composed; the unlock then opens the owner.
        lock.onAppBackgrounded()
        compose.waitForIdle()
        container.closeDatabase()
        container.keyring.close()
        loseMariasDatabase(maria)
        unlock()
        compose.waitForIdle()
        assertEquals("default", container.openVault()?.personId)
        compose.onNodeWithText(recordsTitle("Maria")).assertDoesNotExist()
        compose.onNodeWithTag(HomeTags.OPENED_INSTEAD).assertExists()
    }

    @Test
    fun theTitleComesFromTheSessionsOwnPersonAndNotFromTheNameItWasGiven() {
        setUpApp()
        (container.createPerson("Maria") as PersonCreation.Created).person
        tester().setContent { MedsiloTheme { OpenPersonRecords(container, "Maria", {}, {}, false) } }
        // The owner's database is open; a stale caller still says "Maria".
        compose.onNodeWithText(recordsTitle(application.getString(R.string.person_me))).assertExists()
        compose.onNodeWithText(recordsTitle("Maria")).assertDoesNotExist()
    }

    @Test
    fun theSessionNamesTheOpenPersonAndTheTitleUsesTheirLabel() {
        setUpApp()
        val maria = (container.createPerson("Maria") as PersonCreation.Created).person
        assertEquals("default", checkNotNull(container.recordsSession()).personId)
        assertTrue(container.switchPerson(maria.id))
        val session = checkNotNull(container.recordsSession())
        assertEquals(maria.id, session.personId)
        assertEquals("Maria", container.personTitle(session.personId))
        assertEquals(application.getString(R.string.person_me), container.personTitle("default"))
        assertNotNull(container.openVault())
    }

    private fun tester() = StateRestorationTester(compose)
}
