package com.pirlruc.medsilo.ui.trends

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import com.pirlruc.medsilo.ui.records.Load
import com.pirlruc.medsilo.ui.records.RecordsTags
import com.pirlruc.medsilo.ui.theme.MedsiloTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "w411dp-h1600dp")
class TrendsScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private val listEvents = mutableListOf<TrendsEvent>()
    private val detailEvents = mutableListOf<TrendDetailEvent>()
    private val opened = mutableListOf<String>()
    private var backs = 0

    private fun list(state: TrendsUiState) = compose.setContent {
        MedsiloTheme { TrendsScreen(state, { listEvents += it }, { opened += it }) { backs += 1 } }
    }

    private fun detail(state: TrendDetailUiState) = compose.setContent {
        MedsiloTheme { TrendDetailScreen(state, { detailEvents += it }) { backs += 1 } }
    }

    @Test
    fun theListOpensSearchesAndGoesBack() {
        list(TrendsUiState.Open(Load.Ready(TrendSamples.list)))
        compose.onNodeWithTag(TrendsTags.SEARCH).performTextInput("glu")
        compose.onNodeWithTag(TrendsTags.analyte("glucose")).performClick()
        compose.onNodeWithTag(RecordsTags.BACK).performClick()
        assertEquals(listOf(TrendsEvent.Search("glu")), listEvents)
        assertEquals(listOf("glucose"), opened)
        assertEquals(1, backs)
    }

    @Test
    fun theListShowsEmptyNoMatchesFailedAndClosed() {
        var state: TrendsUiState by mutableStateOf(TrendsUiState.Open(Load.Ready(emptyList())))
        compose.setContent { MedsiloTheme { TrendsScreen(state, { listEvents += it }, {}, {}) } }
        compose.onNodeWithTag(TrendsTags.EMPTY).assertExists()
        state = TrendsUiState.Open(Load.Ready(TrendSamples.list), "zzz")
        compose.onNodeWithTag(TrendsTags.NO_MATCHES).assertExists()
        state = TrendsUiState.Open(Load.Failed)
        compose.onNodeWithTag(RecordsTags.RETRY).performClick()
        assertEquals(listOf(TrendsEvent.Retry), listEvents)
        state = TrendsUiState.Open()
        compose.onNodeWithTag(RecordsTags.LOADING).assertExists()
        state = TrendsUiState.Closed
        compose.onNodeWithTag(TrendsTags.CLOSED).assertExists()
    }

    @Test
    fun rowsSelectAndTheSelectionIsAnnounced() {
        detail(TrendDetailUiState.Ready(TrendSamples.differingRanges, "p2"))
        compose.onNodeWithTag(TrendsTags.CHART).assertExists()
        compose.onNodeWithTag(TrendsTags.row("p2")).assertIsSelected()
        compose.onNodeWithTag(TrendsTags.row("p3")).performClick()
        compose.onNodeWithTag(TrendsTags.DETAIL).performScrollToNode(hasTestTag(TrendsTags.DISCLAIMER))
        assertEquals(listOf(TrendDetailEvent.Select("p3")), detailEvents)
    }

    @Test
    fun unplottedResultsAreListedWithTheirReason() {
        detail(TrendDetailUiState.Ready(TrendSamples.onlyUnplotted))
        compose.onNodeWithTag(TrendsTags.UNPLOTTED).assertExists()
        compose.onNodeWithTag(TrendsTags.unplotted("u1")).assertExists()
        compose.onNodeWithTag(TrendsTags.CHART).assertDoesNotExist()
        compose.onNodeWithText("1.1 g/L").assertExists()
    }

    @Test
    fun theOtherTrendStatesHaveTheirMessage() {
        var state: TrendDetailUiState by mutableStateOf(TrendDetailUiState.Loading)
        compose.setContent { MedsiloTheme { TrendDetailScreen(state, { detailEvents += it }, {}) } }
        compose.onNodeWithTag(RecordsTags.LOADING).assertExists()
        state = TrendDetailUiState.Failed
        compose.onNodeWithTag(RecordsTags.RETRY).performClick()
        state = TrendDetailUiState.Missing
        compose.onNodeWithTag(TrendsTags.MISSING).assertExists()
        state = TrendDetailUiState.Closed
        compose.onNodeWithTag(TrendsTags.CLOSED).assertExists()
        assertEquals(listOf(TrendDetailEvent.Retry), detailEvents)
    }
}
