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

    /** The person whose records are open right now, or null while none are. The open vault decides, never an earlier read. */
    fun openId(): String? = if (isOpen()) activeId() else null

    fun create(name: String): PersonRecord?

    /** True when [name] itself is why [create] says no: empty, too long, or already in use. Otherwise a null answer is storage. */
    fun nameRefused(name: String): Boolean = true

    /** Opens [id]'s records. False when they could not be opened; selecting the same person again retries. */
    fun switchTo(id: String): Boolean

    /** False when the active person's records are closed, which is what a failed open leaves behind. */
    fun isOpen(): Boolean = true

    /** False when the person's key slot is missing, so only "finish delete" is offered. */
    fun available(id: String): Boolean

    fun delete(id: String): Boolean

    /** True when the registry of names cannot be read: people are listed as "Person N" and nothing can be added or deleted. */
    fun unreadable(): Boolean = false
}

data class HomeUiState(
    val people: List<PersonRecord> = emptyList(),
    val activeId: String = "",
    /** The person whose records are open, or null while none are. Titles and the "another person is open" check use it. */
    val openId: String? = null,
    val unavailable: Set<String> = emptySet(),
    val peopleUnreadable: Boolean = false,
    val nameRejected: Boolean = false,
    /** The name was fine but the person could not be saved; nothing was added. */
    val addFailed: Boolean = false,
    val switchFailed: Boolean = false,
    val deleteFailed: Boolean = false,
)

/** Outcome of tapping a person. */
enum class Selection {
    /** Already the active person; open the records screen. */
    OPEN,

    /** The active person changed and their database is open; the app stays unlocked. */
    SWITCHED,
    FAILED,
}

sealed interface HomeEvent {
    data class Add(val name: String) : HomeEvent

    data class Delete(val id: String) : HomeEvent

    data object ClearErrors : HomeEvent
}

class HomeViewModel(private val source: PeopleSource) : ViewModel() {
    private val _state = MutableStateFlow(snapshot())
    val state: StateFlow<HomeUiState> = _state.asStateFlow()

    fun onEvent(event: HomeEvent) {
        when (event) {
            is HomeEvent.Add -> add(event.name)
            is HomeEvent.Delete -> delete(event.id)
            HomeEvent.ClearErrors -> _state.update {
                it.copy(nameRejected = false, addFailed = false, switchFailed = false, deleteFailed = false)
            }
        }
    }

    /** Reads everything again. Unlock calls it: this model outlives a lock, and unlock may open another person than before. */
    fun refresh() {
        _state.value = snapshot()
    }

    fun select(id: String): Selection {
        val outcome = when {
            id == source.activeId() && source.isOpen() -> Selection.OPEN
            source.switchTo(id) -> Selection.SWITCHED
            else -> Selection.FAILED
        }
        _state.value = snapshot().copy(switchFailed = outcome == Selection.FAILED)
        return outcome
    }

    private fun delete(id: String) {
        if (source.unreadable()) return
        val deleted = source.delete(id)
        _state.value = snapshot().copy(deleteFailed = !deleted)
    }

    private fun add(name: String) {
        if (source.unreadable()) return
        val created = source.create(name.trim())
        val refused = created == null && source.nameRefused(name)
        _state.value = snapshot().copy(nameRejected = refused, addFailed = created == null && !refused)
    }

    private fun snapshot(): HomeUiState {
        val people = source.people()
        return HomeUiState(
            people = people,
            activeId = source.activeId(),
            openId = source.openId(),
            unavailable = people.filterNot { source.available(it.id) }.map { it.id }.toSet(),
            peopleUnreadable = source.unreadable(),
        )
    }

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

    override fun nameRefused(name: String): Boolean = container.nameRefused(name)

    override fun switchTo(id: String): Boolean = container.switchPerson(id)

    override fun isOpen(): Boolean = container.isDatabaseOpen()

    override fun openId(): String? = container.openVault()?.personId

    override fun available(id: String): Boolean = container.isAvailable(id)

    override fun delete(id: String): Boolean = container.deletePerson(id)

    override fun unreadable(): Boolean = container.peopleUnreadable()
}
