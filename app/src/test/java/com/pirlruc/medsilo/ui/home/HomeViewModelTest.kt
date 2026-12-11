package com.pirlruc.medsilo.ui.home

import com.pirlruc.medsilo.domain.person.PersonRecord
import com.pirlruc.medsilo.domain.person.PersonRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeViewModelTest {
    private class FakePeople(var active: String = "default", var switchOk: Boolean = true) : PeopleSource {
        val missingKeys = mutableSetOf<String>()
        var open = true
        var deleteOk = true

        val rows = PersonRegistry.missing().toMutableList()

        override fun people(): List<PersonRecord> = rows.toList()

        override fun activeId(): String = active

        override fun create(name: String): PersonRecord? {
            val created = PersonRegistry.add(rows, name) ?: return null
            rows += created
            return created
        }

        override fun available(id: String): Boolean = id !in missingKeys

        override fun delete(id: String): Boolean {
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
}
