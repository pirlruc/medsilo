package com.pirlruc.medsilo.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.pirlruc.medsilo.AppContainer
import com.pirlruc.medsilo.domain.person.PersonRecord
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** What the app does with the person profiles on this device. */
interface PeopleSource {
    fun people(): List<PersonRecord>

    fun activeId(): String

    fun create(name: String): PersonRecord?

    fun switchTo(id: String): Boolean
}

data class HomeUiState(
    val people: List<PersonRecord> = emptyList(),
    val activeId: String = "",
    val nameRejected: Boolean = false,
    val switchFailed: Boolean = false,
)

/** Outcome of tapping a person. */
enum class Selection {
    /** Already the active person; open the records screen. */
    OPEN,

    /** The active person changed; the lock must ask for that person's PIN first. */
    SWITCHED,
    FAILED,
}

sealed interface HomeEvent {
    data class Add(val name: String) : HomeEvent

    data object ClearErrors : HomeEvent
}

class HomeViewModel(private val source: PeopleSource) : ViewModel() {
    private val _state = MutableStateFlow(snapshot())
    val state: StateFlow<HomeUiState> = _state.asStateFlow()

    fun onEvent(event: HomeEvent) {
        when (event) {
            is HomeEvent.Add -> add(event.name)
            HomeEvent.ClearErrors -> _state.update { it.copy(nameRejected = false, switchFailed = false) }
        }
    }

    fun select(id: String): Selection {
        val outcome = when {
            id == source.activeId() -> Selection.OPEN
            source.switchTo(id) -> Selection.SWITCHED
            else -> Selection.FAILED
        }
        _state.value = snapshot().copy(switchFailed = outcome == Selection.FAILED)
        return outcome
    }

    private fun add(name: String) {
        val created = source.create(name.trim())
        _state.value = snapshot().copy(nameRejected = created == null)
    }

    private fun snapshot(): HomeUiState = HomeUiState(people = source.people(), activeId = source.activeId())

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory = viewModelFactory {
            initializer { HomeViewModel(ContainerPeople(container)) }
        }
    }
}

class ContainerPeople(private val container: AppContainer) : PeopleSource {
    override fun people(): List<PersonRecord> = container.people()

    override fun activeId(): String = container.personSelection.id

    override fun create(name: String): PersonRecord? = container.createPerson(name)

    override fun switchTo(id: String): Boolean = container.switchPerson(id)
}
