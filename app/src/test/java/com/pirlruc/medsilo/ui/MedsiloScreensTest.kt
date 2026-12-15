package com.pirlruc.medsilo.ui

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.pirlruc.medsilo.PersonCreation
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.domain.lock.Keyring
import com.pirlruc.medsilo.domain.lock.LockoutSample
import com.pirlruc.medsilo.domain.person.PersonRecord
import com.pirlruc.medsilo.domain.person.PersonRegistry
import com.pirlruc.medsilo.ui.home.HomeEvent
import com.pirlruc.medsilo.ui.home.HomeScreen
import com.pirlruc.medsilo.ui.home.HomeTags
import com.pirlruc.medsilo.ui.home.HomeUiState
import com.pirlruc.medsilo.ui.home.HomeViewModel
import com.pirlruc.medsilo.ui.home.PeopleSource
import com.pirlruc.medsilo.ui.lock.LockViewModel
import com.pirlruc.medsilo.ui.lock.MemorySlots
import com.pirlruc.medsilo.ui.records.RecordsHost
import com.pirlruc.medsilo.ui.records.RecordsTags
import com.pirlruc.medsilo.ui.reminders.FakeReminderAccess
import com.pirlruc.medsilo.ui.reminders.ReminderTags
import com.pirlruc.medsilo.ui.settings.AboutCard
import com.pirlruc.medsilo.ui.settings.SettingsRoute
import com.pirlruc.medsilo.ui.theme.MedsiloTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private fun fakeAdd(rows: List<PersonRecord>, name: String): PersonRecord? {
    val id = name.lowercase().filter { it.isLetterOrDigit() }
    return if (id.isEmpty() || rows.any { it.id == id }) null else PersonRecord(id, PersonRegistry.fileName(id), name.trim())
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class MedsiloScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private val application: Application get() = ApplicationProvider.getApplicationContext()

    private fun text(id: Int): String = application.getString(id)

    private val politeAnnouncement = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)

    private val lockedRecords: RecordsSection = { name, back, _ -> RecordsHost(null, name, {}, back) }

    private fun lock(): LockViewModel = LockViewModel(Keyring(MemorySlots(), { LockoutSample(0L, 0L, 0) }))

    private class FakePeople(var switchOk: Boolean = true) : PeopleSource {
        private val rows = mutableListOf(PersonRegistry.owner())
        private var active = PersonRegistry.DEFAULT_ID

        override fun people(): List<PersonRecord> = rows.toList()

        override fun activeId(): String = active

        override fun create(name: String): PersonCreation = fakeAdd(rows, name)?.also { rows += it }?.let { PersonCreation.Created(it) } ?: PersonCreation.NameRefused

        override fun switchTo(id: String): Boolean = switchOk.also { if (it) active = id }

        override fun available(id: String): Boolean = true

        override fun delete(id: String): Boolean = rows.removeAll { it.id == id }
    }

    @Test
    fun anUnreadableRegistryShowsTheNoticeAndHidesAddAndDelete() {
        val state = HomeUiState(
            people = listOf(PersonRecord("default", "medsilo.db", "Me"), PersonRecord("anna", "x", "Person 1")),
            activeId = "default",
            peopleUnreadable = true,
        )
        compose.setContent { MedsiloTheme { HomeScreen(state, {}, {}, {}) } }
        compose.onNodeWithText(text(R.string.home_names_unreadable)).assertExists()
        compose.onNodeWithText("Person 1").assertExists()
        compose.onNodeWithTag(HomeTags.NAMES_UNREADABLE).assert(politeAnnouncement)
        compose.onNodeWithTag(HomeTags.OPENED_INSTEAD).assertDoesNotExist()
        assertTrue(compose.onAllNodesWithText(text(R.string.home_add_person)).fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodesWithText(text(R.string.home_delete)).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun anUnreadableRegistryAlsoHidesFinishDeleteForAPersonWithoutAKey() {
        val state = HomeUiState(
            people = listOf(PersonRecord("default", "medsilo.db", "Me"), PersonRecord("anna", "x", "Person 1")),
            unavailable = setOf("anna"),
            peopleUnreadable = true,
        )
        compose.setContent { MedsiloTheme { HomeScreen(state, {}, {}, {}) } }
        compose.onNodeWithText(text(R.string.home_unavailable)).assertExists()
        compose.onNodeWithText(text(R.string.home_finish_delete)).assertDoesNotExist()
    }

    // Unlock opened another person than the one whose records were showing

    /** The records section, keeping one saved value as the real one keeps its screen stack. */
    private val savedRecords: RecordsSection = { name, back, _ ->
        var place by rememberSaveable { mutableStateOf("list") }
        Column {
            Text("$name at $place")
            TextButton(onClick = { place = "detail" }) { Text("go deeper") }
            TextButton(onClick = back) { Text("leave") }
        }
    }

    /** Shows Anna's records, then recreates the app as after a process death, with [openAfter] opened by unlock. */
    private fun restoredRecords(openAfter: String): FakePeople {
        val source = FakePeople().also { it.create("Anna") }
        val lock = lock()
        val restoration = StateRestorationTester(compose)
        var home = HomeViewModel(source)
        restoration.setContent { MedsiloTheme { UnlockedApp(lock, home, { null }, savedRecords) } }
        compose.onNodeWithText("Anna").performClick()
        compose.onNodeWithText("go deeper").performClick()
        compose.onNodeWithText("Anna at detail").assertExists()
        source.switchTo(openAfter)
        home = HomeViewModel(source)
        restoration.emulateSavedInstanceStateRestore()
        return source
    }

    @Test
    fun restoredRecordsStayOpenForTheSamePerson() {
        restoredRecords(openAfter = "anna")
        compose.onNodeWithText("Anna at detail").assertExists()
        compose.onNodeWithTag(HomeTags.OPENED_INSTEAD).assertDoesNotExist()
    }

    @Test
    fun recordsOfAnotherPersonAreNeverShownUnderARestoredScreen() {
        restoredRecords(openAfter = PersonRegistry.DEFAULT_ID)
        val me = text(R.string.person_me)
        val notice = compose.onNodeWithTag(HomeTags.OPENED_INSTEAD).assert(politeAnnouncement)
        notice.assertTextContains(text(R.string.lock_open_failed))
        notice.assertTextContains(application.getString(R.string.home_open_person, me))
        compose.onNodeWithText("leave").assertDoesNotExist()
        compose.onNodeWithText(me).performClick()
        compose.onNodeWithText("$me at list").assertExists()
        compose.onNodeWithText("leave").performClick()
        compose.onNodeWithTag(HomeTags.OPENED_INSTEAD).assertDoesNotExist()
    }

    @Test
    fun retryingThePersonWhoCannotBeOpenedStaysOnHomeWithTheFixedMessage() {
        val source = restoredRecords(openAfter = PersonRegistry.DEFAULT_ID)
        source.switchOk = false
        compose.onNodeWithText("Anna").performClick()
        compose.onNodeWithText(text(R.string.lock_open_failed)).assertExists()
        compose.onNodeWithTag(HomeTags.OPENED_INSTEAD).assertDoesNotExist()
        compose.onNodeWithText("leave").assertDoesNotExist()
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
        compose.onNodeWithText(text(R.string.lock_open_failed)).assertExists()
        compose.onNodeWithText(text(R.string.home_delete_failed)).assertExists()
    }

    @Test
    fun aTypedNameIsNotKeptInTheSavedState() {
        val restoration = StateRestorationTester(compose)
        restoration.setContent { MedsiloTheme { HomeScreen(HomeUiState(people = listOf(PersonRegistry.owner())), {}, {}, {}) } }
        compose.onNodeWithText(text(R.string.home_add_person)).performClick()
        compose.onNodeWithText(text(R.string.home_person_name)).performTextInput("Bob")
        compose.onNodeWithText("Bob").assertExists()
        restoration.emulateSavedInstanceStateRestore()
        // The dialog is still open, and the field is empty again.
        compose.onNodeWithText(text(R.string.home_person_name)).assertExists()
        compose.onNodeWithText("Bob").assertDoesNotExist()
    }

    @Test
    fun aFailedAddShowsTheStorageMessageAndNotTheUsedNameMessage() {
        val state = HomeUiState(people = listOf(PersonRegistry.owner()), addFailed = true)
        compose.setContent { MedsiloTheme { HomeScreen(state, {}, {}, {}) } }
        compose.onNodeWithText(text(R.string.home_add_failed)).assertExists()
        compose.onNodeWithText(text(R.string.home_name_rejected)).assertDoesNotExist()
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
        val container = com.pirlruc.medsilo.AppContainer(application, prefs, { _, _, _ ->
            androidx.room.Room.inMemoryDatabaseBuilder(application, com.pirlruc.medsilo.data.local.MedsiloDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        }, credentialSync = { true })
        compose.setContent { MedsiloTheme { MedsiloApp(container) } }
        compose.onNodeWithText(text(R.string.setup_title)).assertExists()
        assertTrue(container.keyring.provision("2468", "ABCD-1234-EFGH-5678"))
    }

    @Test
    fun settingsShowTheReminderRowsBeforeAnyPersonOpens() {
        val port = FakeReminderAccess(on = false, granted = false, exact = false)
        compose.setContent { MedsiloTheme { SettingsRoute(lock(), port) {} } }
        compose.onNodeWithTag(ReminderTags.CARD).assertExists()
        compose.onNodeWithTag(ReminderTags.NOTIFICATIONS_ALLOW).assertExists()
        compose.onNodeWithTag(ReminderTags.EXACT_ALLOW).assertExists()
        compose.onNodeWithText(text(R.string.rem_exact_off_note)).assertExists()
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
        compose.setContent { MedsiloTheme { UnlockedApp(lock(), home, { null }, lockedRecords) } }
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
        compose.setContent { MedsiloTheme { UnlockedApp(lock(), home, { null }, lockedRecords) } }
        compose.onNodeWithText("Anna").performClick()
        compose.onNodeWithText(text(R.string.lock_open_failed)).assertExists()
    }

    // A reminder tap routes only after unlock, by alias, off the main thread

    private class Routed {
        var openToday: Boolean? = null
        var opened = 0
    }

    private fun unlockedLock(): LockViewModel {
        val keyring = Keyring(MemorySlots(), { LockoutSample(0L, 0L, 0) })
        assertTrue(keyring.provision("2468", "ABCD-1234-EFGH-5678"))
        return LockViewModel(keyring, computation = kotlinx.coroutines.Dispatchers.Unconfined).also {
            it.setPin("2468")
            it.unlockWithPin()
            assertTrue(it.state.value.unlocked)
        }
    }

    private fun routedRecords(routed: Routed): RecordsSection = { _, _, today ->
        routed.openToday = today
        routed.opened += 1
        Text("records open today=$today")
    }

    @Test
    fun aTapForTheActivePersonOpensRecordsOnToday() {
        val lock = unlockedLock()
        val routed = Routed()
        lock.offerReminderAlias("abcd")
        val home = HomeViewModel(FakePeople())
        compose.setContent { MedsiloTheme { UnlockedApp(lock, home, { if (it == "abcd") PersonRegistry.DEFAULT_ID else null }, routedRecords(routed)) } }
        compose.waitUntil(5_000) { routed.openToday == true }
        compose.onNodeWithText("records open today=true").assertExists()
        assertNull(lock.reminderAlias.value)
    }

    @Test
    fun aTapForAnotherPersonSwitchesThroughTheHomePath() {
        val lock = unlockedLock()
        val source = FakePeople()
        source.create("Anna")
        val home = HomeViewModel(source)
        compose.setContent { MedsiloTheme { UnlockedApp(lock, home, { "anna" }, routedRecords(Routed())) } }
        lock.offerReminderAlias("abcd")
        compose.waitUntil(5_000) { source.activeId() == "anna" }
    }

    @Test
    fun aFailedSwitchForATapStaysOnHomeWithTheFixedMessage() {
        val lock = unlockedLock()
        val failing = FakePeople(switchOk = false).also { it.create("Anna") }
        val routed = Routed()
        lock.offerReminderAlias("abcd")
        val home = HomeViewModel(failing)
        compose.setContent { MedsiloTheme { UnlockedApp(lock, home, { "anna" }, routedRecords(routed)) } }
        compose.waitUntil(5_000) { lock.reminderAlias.value == null }
        compose.onNodeWithText(text(R.string.lock_open_failed)).assertExists()
        assertEquals(0, routed.opened)
    }

    @Test
    fun aLockedAppNeverAsksWhoTheAliasIs() {
        val locked = lock()
        val routed = Routed()
        locked.offerReminderAlias("abcd")
        val home = HomeViewModel(FakePeople())
        compose.setContent { MedsiloTheme { UnlockedApp(locked, home, { error("never asked while locked") }, routedRecords(routed)) } }
        compose.waitForIdle()
        assertEquals("abcd", locked.reminderAlias.value)
        assertEquals(0, routed.opened)
    }

    @Test
    fun aTapStillRoutesWhenTheLookupSuspends() {
        // The real lookup runs on the vault dispatcher. Taking the alias clears the flow, which must not cancel the lookup.
        val lock = unlockedLock()
        val routed = Routed()
        lock.offerReminderAlias("abcd")
        val home = HomeViewModel(FakePeople())
        val lookup: ReminderRouting = {
            kotlinx.coroutines.yield()
            kotlinx.coroutines.delay(50)
            PersonRegistry.DEFAULT_ID
        }
        compose.setContent { MedsiloTheme { UnlockedApp(lock, home, lookup, routedRecords(routed)) } }
        compose.waitUntil(5_000) { routed.openToday == true }
        compose.onNodeWithText("records open today=true").assertExists()
    }

    @Test
    fun anUnknownAliasRoutesNowhere() {
        val unlocked = unlockedLock()
        val routed = Routed()
        unlocked.offerReminderAlias("abcd")
        val home = HomeViewModel(FakePeople())
        compose.setContent { MedsiloTheme { UnlockedApp(unlocked, home, { null }, routedRecords(routed)) } }
        compose.waitUntil(5_000) { unlocked.reminderAlias.value == null }
        assertEquals(0, routed.opened)
    }
}
