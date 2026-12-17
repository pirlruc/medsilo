package com.pirlruc.medsilo.ui.home

import com.pirlruc.medsilo.PersonCreation
import com.pirlruc.medsilo.calendar.CleanupReport
import com.pirlruc.medsilo.calendar.CleanupResult
import com.pirlruc.medsilo.calendar.QuiesceToken
import com.pirlruc.medsilo.calendar.SkipReason
import com.pirlruc.medsilo.domain.person.PersonRecord
import com.pirlruc.medsilo.domain.person.PersonRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private fun fakeAdd(rows: List<PersonRecord>, name: String): PersonRecord? {
    val id = name.lowercase().filter { it.isLetterOrDigit() }
    return if (id.isEmpty() || rows.any { it.id == id }) null else PersonRecord(id, PersonRegistry.fileName(id), name.trim())
}

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {
    @Before
    fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetMainDispatcher() = Dispatchers.resetMain()

    private class FakePeople(var active: String = "default", var switchOk: Boolean = true) : PeopleSource {
        val missingKeys = mutableSetOf<String>()
        var open = true
        var deleteOk = true
        var unreadable = false
        var refused = true
        var calls = 0
        var keyring = true
        var cleanups = 0
        var cleanup: suspend () -> CleanupResult = { CleanupResult.Done(CleanupReport(), null) }

        val rows = mutableListOf(PersonRegistry.owner())

        override fun people(): List<PersonRecord> = rows.toList()

        override fun activeId(): String = active

        override fun unreadable(): Boolean = unreadable

        override fun create(name: String): PersonCreation {
            calls++
            val created = fakeAdd(rows, name) ?: return if (refused) PersonCreation.NameRefused else PersonCreation.StorageFailed
            rows += created
            return PersonCreation.Created(created)
        }

        override fun available(id: String): Boolean = id !in missingKeys

        override fun delete(id: String): Boolean {
            calls++
            if (!deleteOk) return false
            rows.removeAll { it.id == id }
            return true
        }

        override fun switchTo(id: String): Boolean {
            if (!switchOk) return false
            active = id
            open = true
            return true
        }

        override fun isOpen(): Boolean = open

        override suspend fun cleanUp(id: String): CleanupResult {
            cleanups++
            return cleanup()
        }

        override fun keyringOpen(): Boolean = keyring
    }

    private fun tokenCounting(resumed: IntArray) = QuiesceToken { resumed[0]++ }

    @Test
    fun theOpenIdIsTheActivePersonWhileOpenAndNullWhileClosed() {
        val source = FakePeople(active = "anna")
        val model = HomeViewModel(source)
        assertEquals("anna", model.state.value.openId)
        source.open = false
        model.refresh()
        assertEquals(null, model.state.value.openId)
        assertEquals("anna", model.state.value.activeId)
    }

    @Test
    fun refreshReadsPeopleAndWhoIsOpenAgainAndDropsOldErrors() {
        val source = FakePeople()
        val model = HomeViewModel(source)
        source.switchOk = false
        model.select("anna")
        assertTrue(model.state.value.switchFailed)
        source.rows += PersonRecord("anna", PersonRegistry.fileName("anna"), "Anna")
        source.active = "anna"
        model.refresh()
        assertEquals(listOf("default", "anna"), model.state.value.people.map { it.id })
        assertEquals("anna", model.state.value.openId)
        assertFalse(model.state.value.switchFailed)
    }

    @Test
    fun aGoodNameThatCouldNotBeStoredIsAStorageFailureAndNotAnUsedName() {
        val source = FakePeople()
        val model = HomeViewModel(source)
        source.refused = false
        model.onEvent(HomeEvent.Add(" "))
        assertTrue(model.state.value.addFailed)
        assertFalse(model.state.value.nameRejected)
        model.onEvent(HomeEvent.ClearErrors)
        assertFalse(model.state.value.addFailed)
        source.refused = true
        model.onEvent(HomeEvent.Add(" "))
        assertTrue(model.state.value.nameRejected)
        assertFalse(model.state.value.addFailed)
        model.onEvent(HomeEvent.Add("Anna"))
        assertFalse(model.state.value.addFailed)
    }

    @Test
    fun startsWithTheOwnerSelected() {
        val state = HomeViewModel(FakePeople()).state.value
        assertEquals(listOf("default"), state.people.map { it.id })
        assertEquals("default", state.activeId)
        assertFalse(state.nameRejected)
    }

    @Test
    fun addAppendsAndRejectsBlankOrDuplicateNames() {
        val model = HomeViewModel(FakePeople())
        model.onEvent(HomeEvent.Add("  Anna "))
        assertEquals(listOf("default", "anna"), model.state.value.people.map { it.id })
        assertFalse(model.state.value.nameRejected)
        model.onEvent(HomeEvent.Add("anna"))
        assertTrue(model.state.value.nameRejected)
        model.onEvent(HomeEvent.ClearErrors)
        assertFalse(model.state.value.nameRejected)
        model.onEvent(HomeEvent.Add(" "))
        assertTrue(model.state.value.nameRejected)
    }

    @Test
    fun selectReportsOpenSwitchedOrFailed() {
        val source = FakePeople()
        val model = HomeViewModel(source)
        model.onEvent(HomeEvent.Add("Anna"))
        assertEquals(Selection.OPEN, model.select("default"))
        assertEquals(Selection.SWITCHED, model.select("anna"))
        assertEquals("anna", model.state.value.activeId)
        source.switchOk = false
        assertEquals(Selection.FAILED, model.select("default"))
        assertTrue(model.state.value.switchFailed)
        model.onEvent(HomeEvent.ClearErrors)
        assertFalse(model.state.value.switchFailed)
    }

    @Test
    fun selectingTheActivePersonWhoseRecordsAreClosedRetriesTheOpen() {
        val source = FakePeople()
        val model = HomeViewModel(source)
        source.open = false
        source.switchOk = false
        assertEquals(Selection.FAILED, model.select("default"))
        assertTrue(model.state.value.switchFailed)
        source.switchOk = true
        assertEquals(Selection.SWITCHED, model.select("default"))
        assertFalse(model.state.value.switchFailed)
        assertEquals(Selection.OPEN, model.select("default"))
    }

    @Test
    fun deleteRemovesTheRowAndReportsFailure() {
        val source = FakePeople()
        val model = HomeViewModel(source)
        model.onEvent(HomeEvent.Add("Anna"))
        model.onEvent(HomeEvent.Delete("anna"))
        assertEquals(listOf("default"), model.state.value.people.map { it.id })
        assertFalse(model.state.value.deleteFailed)
        source.deleteOk = false
        model.onEvent(HomeEvent.Delete("default"))
        assertTrue(model.state.value.deleteFailed)
        model.onEvent(HomeEvent.ClearErrors)
        assertFalse(model.state.value.deleteFailed)
    }

    @Test
    fun rowsWithoutAKeyAreUnavailable() {
        val source = FakePeople()
        val model = HomeViewModel(source)
        model.onEvent(HomeEvent.Add("Anna"))
        source.missingKeys += "anna"
        model.onEvent(HomeEvent.ClearErrors)
        model.onEvent(HomeEvent.Delete("ghost"))
        assertEquals(setOf("anna"), model.state.value.unavailable)
    }

    @Test
    fun anUnreadableRegistryShowsTheStateAndRefusesAddAndDelete() {
        val source = FakePeople()
        HomeViewModel(source).onEvent(HomeEvent.Add("Anna"))
        source.unreadable = true
        val model = HomeViewModel(source)
        assertTrue(model.state.value.peopleUnreadable)
        val calls = source.calls
        model.onEvent(HomeEvent.Add("Bob"))
        model.onEvent(HomeEvent.Delete("anna"))
        assertEquals(calls, source.calls)
        assertFalse(model.state.value.nameRejected)
        assertFalse(model.state.value.deleteFailed)
        assertEquals(listOf("default", "anna"), model.state.value.people.map { it.id })
    }

    private fun withAnna(): Pair<FakePeople, HomeViewModel> {
        val source = FakePeople()
        val model = HomeViewModel(source)
        model.onEvent(HomeEvent.Add("Anna"))
        return source to model
    }

    @Test
    fun theDeleteOutcomeSurvivesARefreshUntilClearedOrReplaced() {
        val (source, model) = withAnna()
        source.cleanup = { CleanupResult.TimedOut(CleanupReport(failed = 1), null) }
        model.onEvent(HomeEvent.Delete("anna"))
        val report = CleanupReport(failed = 1)
        assertEquals(report, model.state.value.calendarReport)
        model.refresh()
        assertEquals(report, model.state.value.calendarReport)
        model.onEvent(HomeEvent.ClearErrors)
        model.refresh()
        assertNull(model.state.value.calendarReport)
        model.onEvent(HomeEvent.Add("Bob"))
        model.onEvent(HomeEvent.Delete("bob"))
        assertEquals(report, model.state.value.calendarReport)
        model.onEvent(HomeEvent.Add("Cy"))
        source.cleanup = { CleanupResult.TimedOut(CleanupReport(notReached = 2), null) }
        model.onEvent(HomeEvent.Delete("cy"))
        model.refresh()
        assertEquals(CleanupReport(notReached = 2), model.state.value.calendarReport)
    }

    @Test
    fun deleteNotFinishedSurvivesARefreshUntilCleared() {
        val (source, model) = withAnna()
        source.cleanup = { CleanupResult.Cancelled(null) }
        model.onEvent(HomeEvent.Delete("anna"))
        model.refresh()
        assertTrue(model.state.value.deleteNotFinished)
        model.onEvent(HomeEvent.ClearErrors)
        model.refresh()
        assertFalse(model.state.value.deleteNotFinished)
    }

    @Test
    fun aCancelledCleanupStopsTheDeleteAndLetsTheWriterGo() {
        val (source, model) = withAnna()
        val resumed = IntArray(1)
        source.cleanup = { CleanupResult.Cancelled(tokenCounting(resumed)) }
        val before = source.calls
        model.onEvent(HomeEvent.Delete("anna"))
        assertEquals(before, source.calls)
        assertTrue(model.state.value.deleteNotFinished)
        assertFalse(model.state.value.deleteFailed)
        assertEquals(1, resumed[0])
        assertTrue(model.state.value.people.any { it.id == "anna" })
        model.onEvent(HomeEvent.ClearErrors)
        assertFalse(model.state.value.deleteNotFinished)
    }

    @Test
    fun aClosedKeyringStopsTheDeleteToo() {
        val (source, model) = withAnna()
        val resumed = IntArray(1)
        source.cleanup = { CleanupResult.Done(CleanupReport(), tokenCounting(resumed)) }
        source.keyring = false
        val before = source.calls
        model.onEvent(HomeEvent.Delete("anna"))
        assertEquals(before, source.calls)
        assertTrue(model.state.value.deleteNotFinished)
        assertEquals(1, resumed[0])
    }

    @Test
    fun aFailedDeleteResumesTheWriterButASuccessfulOneDoesNot() {
        val (source, model) = withAnna()
        val resumed = IntArray(1)
        source.cleanup = { CleanupResult.Done(CleanupReport(), tokenCounting(resumed)) }
        source.deleteOk = false
        model.onEvent(HomeEvent.Delete("anna"))
        assertTrue(model.state.value.deleteFailed)
        assertEquals(1, resumed[0])
        source.deleteOk = true
        model.onEvent(HomeEvent.Delete("anna"))
        assertEquals(1, resumed[0])
        assertEquals(listOf("default"), model.state.value.people.map { it.id })
    }

    @Test
    fun aSkippedOrTimedOutCleanupStillDeletes() {
        val (source, model) = withAnna()
        source.cleanup = { CleanupResult.Skipped(SkipReason.NO_FILE, CleanupReport(), null) }
        model.onEvent(HomeEvent.Delete("anna"))
        assertEquals(listOf("default"), model.state.value.people.map { it.id })
        model.onEvent(HomeEvent.Add("Bob"))
        source.cleanup = { CleanupResult.TimedOut(CleanupReport(failed = 1), null) }
        model.onEvent(HomeEvent.Delete("bob"))
        assertEquals(listOf("default"), model.state.value.people.map { it.id })
        assertEquals(CleanupReport(failed = 1), model.state.value.calendarReport)
    }

    @Test
    fun theReportIsShownOnlyWhenSomethingWasLeft() {
        val (source, model) = withAnna()
        source.cleanup = { CleanupResult.Done(CleanupReport(removed = 3), null) }
        model.onEvent(HomeEvent.Delete("anna"))
        assertNull(model.state.value.calendarReport)
        model.onEvent(HomeEvent.Add("Bob"))
        source.cleanup = { CleanupResult.Done(CleanupReport(removed = 1, extraCopies = 2, skipped = 1), null) }
        model.onEvent(HomeEvent.Delete("bob"))
        assertEquals(CleanupReport(removed = 1, extraCopies = 2, skipped = 1), model.state.value.calendarReport)
        model.onEvent(HomeEvent.ClearErrors)
        assertNull(model.state.value.calendarReport)
    }

    @Test
    fun anUncheckedOrPartlyNotReachedTimeoutIsReportedAndThePersonIsStillDeleted() {
        val (source, model) = withAnna()
        source.cleanup = { CleanupResult.TimedOut(CleanupReport(unchecked = true), null) }
        model.onEvent(HomeEvent.Delete("anna"))
        assertEquals(CleanupReport(unchecked = true), model.state.value.calendarReport)
        assertEquals(1, model.state.value.people.size)
        assertFalse(model.state.value.deleteFailed)
        val (second, again) = withAnna()
        second.cleanup = { CleanupResult.TimedOut(CleanupReport(removed = 2, notReached = 1), null) }
        again.onEvent(HomeEvent.Delete("anna"))
        assertEquals(CleanupReport(removed = 2, notReached = 1), again.state.value.calendarReport)
        assertEquals(1, again.state.value.people.size)
    }

    @Test
    fun aSecondTapWhileTheFirstRunsStartsNothing() {
        val (source, model) = withAnna()
        val gate = CompletableDeferred<Unit>()
        source.cleanup = {
            gate.await()
            CleanupResult.Done(CleanupReport(), null)
        }
        model.onEvent(HomeEvent.Delete("anna"))
        model.onEvent(HomeEvent.Delete("anna"))
        assertEquals(1, source.cleanups)
        gate.complete(Unit)
        assertEquals(listOf("default"), model.state.value.people.map { it.id })
        assertEquals(1, source.cleanups)
        model.onEvent(HomeEvent.Add("Anna"))
        model.onEvent(HomeEvent.Delete("anna"))
        assertEquals(2, source.cleanups)
    }
}
