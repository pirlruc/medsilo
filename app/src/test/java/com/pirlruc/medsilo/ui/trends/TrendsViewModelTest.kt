package com.pirlruc.medsilo.ui.trends

import androidx.lifecycle.ViewModelStore
import com.pirlruc.medsilo.ui.records.FakeRecordsData
import com.pirlruc.medsilo.ui.records.Load
import com.pirlruc.medsilo.ui.records.createdIn
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TrendsViewModelTest {
    private val data = FakeRecordsData()
    private val store = ViewModelStore()

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        store.clear()
        Dispatchers.resetMain()
    }

    private fun open(model: TrendsViewModel) = model.state.value as TrendsUiState.Open

    @Test
    fun theListFollowsTheDatabaseAndSearches() {
        val model = createdIn(store) { TrendsViewModel(data) }
        assertEquals(Load.Ready(emptyList<Any>()), open(model).items)
        data.trendable.value = TrendSamples.list
        assertEquals(Load.Ready(TrendSamples.list), open(model).items)
        model.onEvent(TrendsEvent.Search("chol"))
        assertEquals(listOf("cholesterol_total"), open(model).visible.map { it.analyte.id })
    }

    @Test
    fun aFailedReadIsRetried() {
        data.failTrends = IOException("synthetic")
        val model = createdIn(store) { TrendsViewModel(data) }
        assertEquals(Load.Failed, open(model).items)
        data.failTrends = null
        data.trendable.value = TrendSamples.list
        model.onEvent(TrendsEvent.Retry)
        assertEquals(Load.Ready(TrendSamples.list), open(model).items)
    }

    @Test
    fun aLockClosesTheListForGoodAndLateRowsAreIgnored() {
        val model = createdIn(store) { TrendsViewModel(data) }
        assertEquals(1, data.watchers)
        data.closeVault()
        assertEquals(TrendsUiState.Closed, model.state.value)
        data.trendable.value = TrendSamples.list
        model.onEvent(TrendsEvent.Retry)
        model.onEvent(TrendsEvent.Search("x"))
        assertEquals(TrendsUiState.Closed, model.state.value)
    }

    @Test
    fun clearingTheStoreDisposesTheVaultWatcher() {
        createdIn(store) { TrendsViewModel(data) }
        createdIn(store) { TrendDetailViewModel("glucose", data) }
        assertEquals(2, data.watchers)
        store.clear()
        assertEquals(0, data.watchers)
    }

    @Test
    fun theTrendLoadsSelectsAndGoesMissing() {
        val model = createdIn(store) { TrendDetailViewModel("glucose", data) }
        assertEquals(TrendDetailUiState.Missing, model.state.value)
        data.trends.value = mapOf("glucose" to TrendSamples.sameRange)
        assertEquals(TrendDetailUiState.Ready(TrendSamples.sameRange), model.state.value)
        model.onEvent(TrendDetailEvent.Select("p3"))
        assertEquals(TrendDetailUiState.Ready(TrendSamples.sameRange, "p3"), model.state.value)
        model.onEvent(TrendDetailEvent.Retry)
        assertEquals(TrendDetailUiState.Ready(TrendSamples.sameRange, "p3"), model.state.value)
        data.trends.value = emptyMap()
        assertEquals(TrendDetailUiState.Missing, model.state.value)
    }

    @Test
    fun aFailedTrendIsRetriedAndALockClosesIt() {
        data.failTrends = IOException("synthetic")
        val model = createdIn(store) { TrendDetailViewModel("glucose", data) }
        assertEquals(TrendDetailUiState.Failed, model.state.value)
        data.failTrends = null
        data.trends.value = mapOf("glucose" to TrendSamples.single)
        model.onEvent(TrendDetailEvent.Retry)
        assertEquals(TrendDetailUiState.Ready(TrendSamples.single), model.state.value)
        data.closeVault()
        assertEquals(TrendDetailUiState.Closed, model.state.value)
        data.trends.value = mapOf("glucose" to TrendSamples.sameRange)
        model.onEvent(TrendDetailEvent.Retry)
        assertEquals(TrendDetailUiState.Closed, model.state.value)
    }
}
