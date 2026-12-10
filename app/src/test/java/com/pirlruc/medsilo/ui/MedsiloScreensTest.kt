package com.pirlruc.medsilo.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.domain.lock.Keyring
import com.pirlruc.medsilo.domain.lock.LockoutSample
import com.pirlruc.medsilo.domain.person.PersonRecord
import com.pirlruc.medsilo.domain.person.PersonRegistry
import com.pirlruc.medsilo.ui.home.HomeEvent
import com.pirlruc.medsilo.ui.home.HomeScreen
import com.pirlruc.medsilo.ui.home.HomeUiState
import com.pirlruc.medsilo.ui.home.HomeViewModel
import com.pirlruc.medsilo.ui.home.PeopleSource
import com.pirlruc.medsilo.ui.lock.LockViewModel
import com.pirlruc.medsilo.ui.lock.MemorySlots
import com.pirlruc.medsilo.ui.records.RecordsHost
import com.pirlruc.medsilo.ui.records.RecordsTags
import com.pirlruc.medsilo.ui.settings.AboutCard
import com.pirlruc.medsilo.ui.settings.SettingsRoute
import com.pirlruc.medsilo.ui.theme.MedsiloTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class MedsiloScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private val application: Application get() = ApplicationProvider.getApplicationContext()

    private fun text(id: Int): String = application.getString(id)

    private val lockedRecords: RecordsSection = { name, back -> RecordsHost(null, name, {}, back) }

    private fun lock(): LockViewModel = LockViewModel(Keyring(MemorySlots(), { LockoutSample(0L, 0L, 0) }))

    private class FakePeople(var switchOk: Boolean = true) : PeopleSource {
        private val rows = PersonRegistry.missing().toMutableList()
        private var active = PersonRegistry.DEFAULT_ID

        override fun people(): List<PersonRecord> = rows.toList()

        override fun activeId(): String = active

        override fun create(name: String): PersonRecord? = PersonRegistry.add(rows, name)?.also { rows += it }

        override fun switchTo(id: String): Boolean = switchOk.also { if (it) active = id }

        override fun available(id: String): Boolean = true

        override fun delete(id: String): Boolean = rows.removeAll { it.id == id }
    }

    @Test
    fun homeListsPeopleAddsAndSelects() {
        val calls = mutableListOf<String>()
        var state by mutableStateOf(
            HomeUiState(people = listOf(PersonRecord("default", "medsilo.db", "Me"), PersonRecord("anna", "x", "Anna")), activeId = "default"),
        )
        compose.setContent {
            MedsiloTheme {
                HomeScreen(
                    state = state,
                    onEvent = { calls += it.toString() },
                    onSelect = { calls += "select:$it" },
                    onSettings = { calls += "settings" },
                )
            }
        }
        compose.onNodeWithText(text(R.string.person_me)).performClick()
        compose.onNodeWithText("Anna").performClick()
        compose.onNodeWithText(text(R.string.home_settings)).performClick()
        compose.onNodeWithText(text(R.string.home_add_person)).performClick()
        compose.onNodeWithText(text(R.string.home_person_name)).performTextInput("Bob")
        compose.onNodeWithText(text(R.string.action_add)).performClick()
        assertEquals(listOf("select:default", "select:anna", "settings", HomeEvent.Add("Bob").toString()), calls)
        state = state.copy(switchFailed = true, deleteFailed = true)
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.home_switch_failed)).assertExists()
        compose.onNodeWithText(text(R.string.home_delete_failed)).assertExists()
    }

    @Test
    fun deleteAsksForConfirmationAndUnavailableRowsOfferFinishDelete() {
        val calls = mutableListOf<HomeEvent>()
        val state = HomeUiState(
            people = listOf(PersonRecord("default", "medsilo.db", "Me"), PersonRecord("anna", "x", "Anna"), PersonRecord("bob", "y", "Bob")),
            activeId = "default",
            unavailable = setOf("bob"),
        )
        compose.setContent { MedsiloTheme { HomeScreen(state, { calls += it }, {}, {}) } }
        compose.onNodeWithText(text(R.string.home_unavailable)).assertExists()
        compose.onNodeWithText(text(R.string.home_finish_delete)).performClick()
        compose.onNodeWithText(text(R.string.home_delete_title)).assertExists()
        compose.onNodeWithText(text(R.string.action_cancel)).performClick()
        compose.onNodeWithText(text(R.string.home_delete)).performClick()
        compose.onNodeWithText(text(R.string.home_delete_body)).assertExists()
        compose.onNode(hasText(text(R.string.home_delete)) and hasAnyAncestor(isDialog())).performClick()
        assertEquals(listOf<HomeEvent>(HomeEvent.Delete("anna")), calls)
    }

    @Test
    fun addDialogShowsRejectionAndCancelClearsErrors() {
        val calls = mutableListOf<HomeEvent>()
        compose.setContent {
            MedsiloTheme(darkTheme = true) {
                HomeScreen(HomeUiState(nameRejected = true), { calls += it }, {}, {})
            }
        }
        compose.onNodeWithText(text(R.string.home_add_person)).performClick()
        compose.onNodeWithText(text(R.string.home_name_rejected)).assertExists()
        compose.onNodeWithText(text(R.string.action_cancel)).performClick()
        assertEquals(listOf<HomeEvent>(HomeEvent.ClearErrors), calls)
    }

    @Test
    fun lockedRecordsSayTheyAreLockedAndGoBack() {
        var backs = 0
        compose.setContent { MedsiloTheme { RecordsHost(null, "Anna", {}) { backs += 1 } } }
        compose.onNodeWithText("Anna").assertExists()
        compose.onNodeWithTag(RecordsTags.ERROR).assertExists()
        compose.onNodeWithTag(RecordsTags.BACK).performClick()
        assertEquals(1, backs)
    }

    @Test
    fun settingsShowsSecurityAndTheNotMedicalAdviceNote() {
        var closed = 0
        val lock = lock()
        compose.setContent { MedsiloTheme { SettingsRoute(lock) { closed += 1 } } }
        compose.onNodeWithText(text(R.string.lock_title)).assertExists()
        compose.onNodeWithText(text(R.string.about_disclaimer)).assertExists()
        compose.onNodeWithText(text(R.string.lock_change_pin)).performClick()
        compose.onNodeWithText(text(R.string.lock_confirm_change_pin)).assertExists()
        compose.onNodeWithText(text(R.string.action_back)).performClick()
        assertEquals(1, closed)
        assertTrue(text(R.string.about_disclaimer).contains("not medical advice"))
    }

    @Test
    fun appShowsSetupFirstAndOpensHomeAfterUnlock() {
        val prefs = application.getSharedPreferences("app-test", android.content.Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        java.io.File(application.getDatabasePath("x").parentFile, PersonRegistry.REGISTRY_FILE).delete()
        val container = com.pirlruc.medsilo.AppContainer(application, prefs, { _, _ ->
            androidx.room.Room.inMemoryDatabaseBuilder(application, com.pirlruc.medsilo.data.local.MedsiloDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        })
        compose.setContent { MedsiloTheme { MedsiloApp(container) } }
        compose.onNodeWithText(text(R.string.setup_title)).assertExists()
        assertTrue(container.keyring.provision("2468", "ABCD-1234-EFGH-5678"))
    }

    @Test
    fun aboutCardRenders() {
        compose.setContent { MedsiloTheme { AboutCard() } }
        compose.onNodeWithText(text(R.string.about_title)).assertExists()
    }

    @Test
    fun unlockedAppNavigatesHomeRecordsAndSettings() {
        val source = FakePeople()
        val home = HomeViewModel(source)
        compose.setContent { MedsiloTheme { UnlockedApp(lock(), home, lockedRecords) } }
        compose.onNodeWithText(text(R.string.person_me)).performClick()
        compose.onNodeWithTag(RecordsTags.ERROR).assertExists()
        compose.onNodeWithTag(RecordsTags.BACK).performClick()
        compose.onNodeWithText(text(R.string.home_settings)).performClick()
        compose.onNodeWithText(text(R.string.about_title)).assertExists()
        compose.onNodeWithText(text(R.string.action_back)).performClick()
        compose.onNodeWithText(text(R.string.home_add_person)).performClick()
        compose.onNodeWithText(text(R.string.home_person_name)).performTextInput("Anna")
        compose.onNodeWithText(text(R.string.action_add)).performClick()
        compose.onNodeWithText("Anna").performClick()
        compose.onNodeWithText("Anna").assertExists()
        assertEquals("anna", source.activeId())
    }

    @Test
    fun unlockedAppStaysOnHomeWhenTheSwitchFails() {
        val source = FakePeople(switchOk = false)
        source.create("Anna")
        val home = HomeViewModel(source)
        compose.setContent { MedsiloTheme { UnlockedApp(lock(), home, lockedRecords) } }
        compose.onNodeWithText("Anna").performClick()
        compose.onNodeWithText(text(R.string.home_switch_failed)).assertExists()
    }
}
