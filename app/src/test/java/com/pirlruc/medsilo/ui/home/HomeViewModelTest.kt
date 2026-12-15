package com.pirlruc.medsilo.ui.home

import com.pirlruc.medsilo.PersonCreation
import com.pirlruc.medsilo.domain.person.PersonRecord
import com.pirlruc.medsilo.domain.person.PersonRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private fun fakeAdd(rows: List<PersonRecord>, name: String): PersonRecord? {
    val id = name.lowercase().filter { it.isLetterOrDigit() }
    return if (id.isEmpty() || rows.any { it.id == id }) null else PersonRecord(id, PersonRegistry.fileName(id), name.trim())
}

class HomeViewModelTest {
    private class FakePeople(var active: String = "default", var switchOk: Boolean = true) : PeopleSource {
        val missingKeys = mutableSetOf<String>()
        var open = true
        var deleteOk = true
        var unreadable = false
        var refused = true
        var calls = 0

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
    }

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
}
