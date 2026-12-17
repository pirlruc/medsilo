package com.pirlruc.medsilo.ui.appointments

import com.pirlruc.medsilo.domain.appointment.Appointment
import com.pirlruc.medsilo.domain.appointment.AppointmentBuckets
import com.pirlruc.medsilo.domain.appointment.CalendarBadge
import com.pirlruc.medsilo.ui.records.Load
import com.pirlruc.medsilo.ui.records.guarded
import java.time.ZoneId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update

/**
 * The split list of one moment: [linked] holds the ids that have a visit record; [deviceZone] is the zone it was split in;
 * [calendar] is the calendar badge of each id that has a calendar link.
 */
data class AppointmentListContent(
    val buckets: AppointmentBuckets,
    val linked: Set<String>,
    val deviceZone: ZoneId,
    val calendar: Map<String, CalendarBadge> = emptyMap(),
) {
    /** Nothing in either bucket. */
    val isEmpty: Boolean get() = buckets.upcoming.isEmpty() && buckets.past.isEmpty()
}

/** The appointment list (CUI-ARCH-001). [Closed] is terminal: the appointments are dropped when the vault closes. */
sealed interface AppointmentListUiState {
    /** [query] is the typed search; it lives in memory only. [leftovers] is the banner of events of deleted appointments. */
    data class Open(
        val query: String = "",
        val content: Load<AppointmentListContent> = Load.Loading,
        val leftovers: LeftoverBanner = LeftoverBanner(),
    ) : AppointmentListUiState {
        /** True when a search is typed, so an empty result reads "no matches" instead of "no appointments yet". */
        val searching: Boolean get() = query.isNotBlank()
    }

    data object Closed : AppointmentListUiState
}

/** What the person did on the list. */
sealed interface AppointmentListEvent {
    data class Search(val text: String) : AppointmentListEvent

    data object ClearSearch : AppointmentListEvent

    data object Retry : AppointmentListEvent
}

/**
 * Upcoming and past appointments of the open person, with search. Which bucket an appointment is in is decided again
 * on every [AppointmentClock.ticks], so an open list moves an appointment to Past once it has ended. [data] is the
 * session's own [AppointmentsData]; it is never looked up again.
 */
class AppointmentListViewModel(private val data: AppointmentsData, private val clock: AppointmentClock) :
    AppointmentScreenModel<AppointmentListUiState>(AppointmentListUiState.Open(), AppointmentListUiState.Closed, data) {
    private val query = MutableStateFlow("")
    private val retries = MutableStateFlow(0)

    init {
        // In direct mode only, pending calendar work is finished and changes in the calendar flagged, through the writer
        // path the detail uses; outside direct mode this makes no provider call.
        track { guarded { data.calendar.reconcileOpen() } }
        track {
            combine(query, retries) { text, _ -> text }.collectLatest { text ->
                update { open(it)?.copy(query = text) ?: it }
                read(text).collect { loaded -> update { open(it)?.copy(content = loaded) ?: it } }
            }
        }
        // A failed read shows no banner rather than failing the list.
        track {
            data.calendar.observeLeftovers().catch { emit(emptyList()) }.collect { rows -> banner { LeftoverReducer.loaded(it, rows) } }
        }
    }

    private fun read(text: String) = combine(data.observeList(text), data.observeLinked(), badges(), clock.ticks()) {
            list,
            linked,
            badges,
            _,
        ->
        content(list, linked, badges)
    }
        .map<AppointmentListContent, Load<AppointmentListContent>> { Load.Ready(it) }
        .onStart { emit(Load.Loading) }
        .catch { emit(Load.Failed) }

    /** A failed calendar read leaves the rows without calendar badges rather than failing the list. */
    private fun badges() = data.calendar.observeBadges().catch { emit(emptyMap()) }

    private fun content(list: List<Appointment>, linked: Set<String>, badges: Map<String, CalendarBadge>): AppointmentListContent {
        val zone = clock.zone()
        return AppointmentListContent(AppointmentBuckets.split(list, clock.now(), zone), linked, zone, badges)
    }

    fun onEvent(event: AppointmentListEvent) {
        if (state.value == AppointmentListUiState.Closed) return
        when (event) {
            is AppointmentListEvent.Search -> query.value = event.text
            AppointmentListEvent.ClearSearch -> query.value = ""
            AppointmentListEvent.Retry -> retries.update { it + 1 }
            is LeftoverEvent -> onLeftover(event)
        }
    }

    /** The banner's reducer decides; a "Try again" it accepted runs here, through the writer like the detail's. */
    private fun onLeftover(event: LeftoverEvent) {
        val (before, after) = banner { LeftoverReducer.event(it, event) }
        if (event !is LeftoverEvent.TryAgain || before?.working != null || after?.working != event.key) return
        track {
            val outcome = guarded { data.calendar.tryAgainLeftover(event.key) }
            banner { LeftoverReducer.triedAgain(it, outcome) }
        }
    }

    /** Applies [change] to the banner of an open list; returns the banners before and after (null once closed). */
    private fun banner(change: (LeftoverBanner) -> LeftoverBanner): Pair<LeftoverBanner?, LeftoverBanner?> {
        val (before, after) = update { open(it)?.let { list -> list.copy(leftovers = change(list.leftovers)) } ?: it }
        return open(before)?.leftovers to open(after)?.leftovers
    }

    private fun open(state: AppointmentListUiState) = state as? AppointmentListUiState.Open
}
