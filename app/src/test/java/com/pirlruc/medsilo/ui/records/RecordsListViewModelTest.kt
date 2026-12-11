package com.pirlruc.medsilo.ui.records

import com.pirlruc.medsilo.domain.record.RecordDetails
import com.pirlruc.medsilo.domain.record.RecordQuery
import com.pirlruc.medsilo.domain.record.RecordType
import io.kotest.property.Arb
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.constant
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.orNull
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RecordsListViewModelTest {
    private val data = FakeRecordsData()

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun loadsRecordsAndTagsThenReactsToChanges() {
        data.tags.value = listOf("synthetic")
        val model = RecordsListViewModel(data)
        assertEquals(Load.Ready(emptyList<Any>()), model.state.value.records)
        assertEquals(listOf("synthetic"), model.state.value.tags)
        assertFalse(model.state.value.filtering)
        val record = RecordSamples.record()
        data.records.value = listOf(record)
        assertEquals(Load.Ready(listOf(record)), model.state.value.records)
    }

    @Test
    fun filtersReachTheQueryAndClearResetsThem() {
        val visit = RecordSamples.record("r1")
        val vaccine = RecordSamples.record("r2", details = RecordDetails.Vaccine("1st dose", "LOT-0"))
        data.records.value = listOf(visit, vaccine)
        val model = RecordsListViewModel(data)
        model.onEvent(RecordsListEvent.ToggleType(RecordType.VACCINE))
        assertEquals(Load.Ready(listOf(vaccine)), model.state.value.records)
        model.onEvent(RecordsListEvent.Search("check"))
        model.onEvent(RecordsListEvent.ToggleTag("synthetic"))
        model.onEvent(RecordsListEvent.SetFrom(10))
        model.onEvent(RecordsListEvent.SetTo(20))
        val expected = RecordQuery("check", setOf(RecordType.VACCINE), 10, 20, setOf("synthetic"))
        assertEquals(expected, model.state.value.query)
        assertEquals(expected, data.queries.last())
        assertTrue(model.state.value.filtering)
        model.onEvent(RecordsListEvent.ClearFilters)
        assertEquals(RecordQuery(), model.state.value.query)
        assertEquals(Load.Ready(listOf(visit, vaccine)), model.state.value.records)
    }

    @Test
    fun failureShowsErrorAndRetryReloads() {
        data.failList = IllegalStateException("closed")
        data.failTags = IOException("closed")
        val model = RecordsListViewModel(data)
        assertEquals(Load.Failed, model.state.value.records)
        assertEquals(emptyList<String>(), model.state.value.tags)
        data.failList = null
        model.onEvent(RecordsListEvent.Retry)
        assertEquals(Load.Ready(emptyList<Any>()), model.state.value.records)
    }

    @Test
    fun rangeEndsMoveTogetherSoTheRangeNeverInverts() {
        val from = RecordsFilter.reduce(RecordQuery(toEpochDay = 5), RecordsListEvent.SetFrom(9))
        assertEquals(9L to 9L, from.fromEpochDay to from.toEpochDay)
        val to = RecordsFilter.reduce(RecordQuery(fromEpochDay = 9), RecordsListEvent.SetTo(3))
        assertEquals(3L to 3L, to.fromEpochDay to to.toEpochDay)
        val cleared = RecordsFilter.reduce(RecordQuery(fromEpochDay = 1, toEpochDay = 2), RecordsListEvent.SetFrom(null))
        assertEquals(null to 2L, cleared.fromEpochDay to cleared.toEpochDay)
        val clearedTo = RecordsFilter.reduce(RecordQuery(fromEpochDay = 1, toEpochDay = 2), RecordsListEvent.SetTo(null))
        assertEquals(1L to null, clearedTo.fromEpochDay to clearedTo.toEpochDay)
        val open = RecordsFilter.reduce(RecordQuery(), RecordsListEvent.SetTo(4))
        assertEquals(null to 4L, open.fromEpochDay to open.toEpochDay)
        val inside = RecordsFilter.reduce(RecordQuery(fromEpochDay = 1, toEpochDay = 8), RecordsListEvent.SetFrom(4))
        assertEquals(4L to 8L, inside.fromEpochDay to inside.toEpochDay)
        val insideTo = RecordsFilter.reduce(RecordQuery(fromEpochDay = 1, toEpochDay = 8), RecordsListEvent.SetTo(4))
        assertEquals(1L to 4L, insideTo.fromEpochDay to insideTo.toEpochDay)
    }

    private val events: Arb<RecordsListEvent> = Arb.choice(
        Arb.string(0..6).map { RecordsListEvent.Search(it) },
        Arb.element(RecordType.entries).map { RecordsListEvent.ToggleType(it) },
        Arb.element("a", "b", "c").map { RecordsListEvent.ToggleTag(it) },
        Arb.long(0L..40L).orNull(0.3).map { RecordsListEvent.SetFrom(it) },
        Arb.long(0L..40L).orNull(0.3).map { RecordsListEvent.SetTo(it) },
        Arb.constant(RecordsListEvent.ClearFilters),
        Arb.constant(RecordsListEvent.Retry),
    )

    /** CUI-TEST-003: whatever the person taps, the range is ordered and the VM state follows the reducer. */
    @Test
    fun anyEventSequenceKeepsTheRangeOrderedAndMatchesTheReducer(): Unit = runBlocking {
        checkAll(200, Arb.list(events, 0..25)) { sequence ->
            val model = RecordsListViewModel(FakeRecordsData())
            var expected = RecordQuery()
            sequence.forEach { event ->
                model.onEvent(event)
                expected = RecordsFilter.reduce(expected, event)
                val query = model.state.value.query
                val from = query.fromEpochDay
                val to = query.toEpochDay
                assertTrue(from == null || to == null || from <= to)
            }
            assertEquals(expected, model.state.value.query)
            assertEquals(expected != RecordQuery(), model.state.value.filtering)
        }
    }

    @Test
    fun togglingTwiceAndRetryAreIdentities(): Unit = runBlocking {
        val queries = Arb.list(events, 0..10).map { list -> list.fold(RecordQuery(), RecordsFilter::reduce) }
        checkAll(200, queries, Arb.element(RecordType.entries), Arb.element("a", "b", "z")) { query, type, tag ->
            val type2 = RecordsFilter.reduce(RecordsFilter.reduce(query, RecordsListEvent.ToggleType(type)), RecordsListEvent.ToggleType(type))
            assertEquals(query, type2)
            val tag2 = RecordsFilter.reduce(RecordsFilter.reduce(query, RecordsListEvent.ToggleTag(tag)), RecordsListEvent.ToggleTag(tag))
            assertEquals(query, tag2)
            assertEquals(query, RecordsFilter.reduce(query, RecordsListEvent.Retry))
            assertEquals(RecordQuery(), RecordsFilter.reduce(query, RecordsListEvent.ClearFilters))
        }
    }

    @Test
    fun aClosedVaultDropsTheListAndIgnoresLaterResultsAndEvents() {
        val data = FakeRecordsData()
        data.records.value = listOf(RecordSamples.record())
        data.tags.value = listOf("heart")
        val model = RecordsListViewModel(data)
        assertTrue(model.state.value.records is Load.Ready)
        data.closeVault()
        val wiped = model.state.value
        assertEquals(RecordsListUiState(wiped = true), wiped)
        data.records.value = listOf(RecordSamples.record(title = "Late"))
        data.tags.value = listOf("late")
        model.onEvent(RecordsListEvent.Search("late"))
        model.onEvent(RecordsListEvent.Retry)
        assertEquals(wiped, model.state.value)
    }

    @Test
    fun clearingTheListViewModelDisposesTheWatcher() {
        val data = FakeRecordsData()
        val store = androidx.lifecycle.ViewModelStore()
        createdIn(store) { RecordsListViewModel(data) }
        assertEquals(1, data.watchers)
        store.clear()
        assertEquals(0, data.watchers)
    }
}
