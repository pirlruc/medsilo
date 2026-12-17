package com.pirlruc.medsilo.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.pirlruc.medsilo.AppContainer
import com.pirlruc.medsilo.PersonCreation
import com.pirlruc.medsilo.calendar.CleanupReport
import com.pirlruc.medsilo.calendar.CleanupResult
import com.pirlruc.medsilo.calendar.SkipReason
import com.pirlruc.medsilo.domain.person.PersonRecord
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the app does with the person profiles on this device. */
interface PeopleSource {
    fun people(): List<PersonRecord>

    fun activeId(): String

    /** The person whose records are open right now, or null while none are. The open vault decides, never an earlier read. */
    fun openId(): String? = if (isOpen()) activeId() else null

    /** Adds a person and says why not when it fails: the name, or storage. Only a refused name may be shown as "name in use". */
    fun create(name: String): PersonCreation

    /** Opens [id]'s records. False when they could not be opened; selecting the same person again retries. */
    fun switchTo(id: String): Boolean

    /** False when the active person's records are closed, which is what a failed open leaves behind. */
    fun isOpen(): Boolean = true

    /** False when the person's key slot is missing, so only "finish delete" is offered. */
    fun available(id: String): Boolean

    fun delete(id: String): Boolean

    /**
     * Removes [id]'s calendar events before [delete]. It never blocks the delete (a skip, a timeout or a failure still lets
     * it go on) but a [CleanupResult.Cancelled] must stop it. The default does nothing.
     */
    suspend fun cleanUp(id: String): CleanupResult = CleanupResult.Skipped(SkipReason.NOT_READY, CleanupReport(), null)

    /** True while the keyring is open. A delete is not started, or not finished, without it. */
    fun keyringOpen(): Boolean = true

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
    /** The name was fine but storage failed. The person may still be in the list when the undo failed too. */
    val addFailed: Boolean = false,
    val switchFailed: Boolean = false,
    val deleteFailed: Boolean = false,
    /** The calendar cleanup was cancelled or the keyring closed, so nothing was deleted: "Delete not finished; try again". */
    val deleteNotFinished: Boolean = false,
    /** What the last delete did to the person's calendar events; null when there was nothing to say. */
    val calendarReport: CleanupReport? = null,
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
    /** Main only: the people whose delete is in flight. A second tap on the same person is ignored. */
    private val deleting = mutableSetOf<String>()
    private val _state = MutableStateFlow(snapshot())
    val state: StateFlow<HomeUiState> = _state.asStateFlow()

    fun onEvent(event: HomeEvent) {
        when (event) {
            is HomeEvent.Add -> add(event.name)
            is HomeEvent.Delete -> delete(event.id)
            HomeEvent.ClearErrors -> _state.update {
                it.copy(
                    nameRejected = false,
                    addFailed = false,
                    switchFailed = false,
                    deleteFailed = false,
                    deleteNotFinished = false,
                    calendarReport = null,
                )
            }
        }
    }

    /**
     * Reads everything again. Unlock calls it: this model outlives a lock, and unlock may open another person than before.
     * The delete outcome (counts only, no PHI) stays in memory across it, so a lock during the cleanup wait does not
     * hide "events may remain". `ClearErrors`, the next delete, or process death clears it.
     */
    fun refresh() {
        val current = _state.value
        _state.value = snapshot().copy(
            calendarReport = current.calendarReport,
            deleteNotFinished = current.deleteNotFinished,
        )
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

    /**
     * Cleans up the person's calendar events, then deletes them. A cancelled cleanup (the session closed) or a closed
     * keyring stops the delete, the writer is let go again, and the person sees "Delete not finished; try again".
     */
    private fun delete(id: String) {
        if (source.unreadable() || !deleting.add(id)) return
        viewModelScope.launch {
            var removed = false
            var result: CleanupResult? = null
            try {
                result = source.cleanUp(id)
                if (result !is CleanupResult.Cancelled && source.keyringOpen()) {
                    removed = source.delete(id)
                    _state.value = snapshot().copy(deleteFailed = !removed, calendarReport = reportOf(result)?.takeIf { removed })
                } else {
                    _state.value = snapshot().copy(deleteNotFinished = true)
                }
            } finally {
                if (!removed) result?.quiesced?.resume()
                deleting.remove(id)
            }
        }
    }

    private fun reportOf(result: CleanupResult): CleanupReport? = when (result) {
        is CleanupResult.Done -> result.report
        is CleanupResult.Skipped -> result.report
        is CleanupResult.TimedOut -> result.report
        is CleanupResult.Failed -> result.report
        is CleanupResult.Cancelled -> null
    }?.takeIf { it.needsAttention }

    private fun add(name: String) {
        if (source.unreadable()) return
        val created = source.create(name.trim())
        _state.value = snapshot().copy(
            nameRejected = created == PersonCreation.NameRefused,
            addFailed = created == PersonCreation.StorageFailed,
        )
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

    override fun create(name: String): PersonCreation = container.createPerson(name)

    override fun switchTo(id: String): Boolean = container.switchPerson(id)

    override fun isOpen(): Boolean = container.isDatabaseOpen()

    override fun openId(): String? = container.openVault()?.personId

    override fun available(id: String): Boolean = container.isAvailable(id)

    override fun delete(id: String): Boolean = container.deletePerson(id)

    override suspend fun cleanUp(id: String): CleanupResult = container.personCleanup.run(id)

    override fun keyringOpen(): Boolean = container.keyring.isOpen()

    override fun unreadable(): Boolean = container.peopleUnreadable()
}
