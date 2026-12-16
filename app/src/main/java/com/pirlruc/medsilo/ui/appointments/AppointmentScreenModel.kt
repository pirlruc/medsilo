package com.pirlruc.medsilo.ui.appointments

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Shared plumbing of the appointment view models (CUI-ARCH-001): one state flow, the jobs that read or write the
 * session's [AppointmentsData], and the wipe on `onVaultClosed`. [closed] is terminal: once set, [update] changes nothing
 * and every late result is dropped. `RecordsStores` is activity-scoped, so `onCleared` does not run at lock; the wipe
 * does not depend on it. Nothing is kept in `SavedStateHandle`: appointment text lives in memory only.
 */
abstract class AppointmentScreenModel<S : Any>(initial: S, private val closed: S, data: AppointmentsData) : ViewModel() {
    private val mutable = MutableStateFlow(initial)

    /** What the screen shows. Appointment text lives here only while the vault is open. */
    val state: StateFlow<S> = mutable.asStateFlow()

    private val jobs = CopyOnWriteArrayList<Job>()

    /** Declared after [mutable] and [jobs], so a vault that is already closed wipes a fully built model. */
    private val closeHandle: DisposableHandle = data.onVaultClosed(::wipe)

    /** Launches [block] in the view model scope; a vault close cancels it. */
    protected fun track(block: suspend CoroutineScope.() -> Unit): Job {
        val job = viewModelScope.launch(block = block)
        jobs += job
        job.invokeOnCompletion { jobs.remove(job) }
        return job
    }

    /** Applies [transform] atomically and returns the states before and after. A closed state never changes. */
    protected fun update(transform: (S) -> S): Pair<S, S> {
        while (true) {
            val before = mutable.value
            if (before == closed) return before to before
            val after = transform(before)
            if (mutable.compareAndSet(before, after)) return before to after
        }
    }

    /** Runs on the vault dispatcher, so it only swaps references: the state first, then the work. */
    private fun wipe() {
        mutable.value = closed
        jobs.forEach { it.cancel() }
    }

    override fun onCleared() {
        closeHandle.dispose()
    }
}
