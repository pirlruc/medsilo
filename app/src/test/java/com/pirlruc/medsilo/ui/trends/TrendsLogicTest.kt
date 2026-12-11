package com.pirlruc.medsilo.ui.trends

import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.domain.chart.ChartAxis
import com.pirlruc.medsilo.domain.lab.Comparator
import com.pirlruc.medsilo.domain.lab.trend.UnplottedReason
import com.pirlruc.medsilo.ui.records.Load
import io.kotest.property.Arb
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.constant
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import java.math.BigDecimal
import java.time.LocalDate
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TrendsLogicTest {
    private val pt = Locale.forLanguageTag("pt-PT")

    @Test
    fun numbersUseTheLocaleSeparatorAndDropTrailingZeros() {
        assertEquals("5.4", ChartText.number(BigDecimal("5.40"), Locale.ENGLISH))
        assertEquals("5,4", ChartText.number(BigDecimal("5.40"), pt))
        assertEquals("100", ChartText.number(BigDecimal("1E+2"), Locale.ENGLISH))
        assertEquals("7", ChartText.tick(7.0, Locale.ENGLISH))
        assertEquals("", ChartText.tick(Double.NaN, Locale.ENGLISH))
    }

    @Test
    fun theDateAxisSwitchesFromDaysToMonthsForLongSpans() {
        val day = LocalDate.of(2026, 3, 4).toEpochDay().toDouble()
        assertEquals("4 Mar", ChartText.labeler(Locale.ENGLISH, 30.0).label(ChartAxis.X, day))
        assertEquals("Mar 2026", ChartText.labeler(Locale.ENGLISH, 365.0).label(ChartAxis.X, day))
        assertEquals("2,5", ChartText.labeler(pt, 30.0).label(ChartAxis.Y, 2.5))
    }

    @Test
    fun valuesKeepTheirComparatorAndUnit() {
        assertEquals("92 mg/dL", TrendText.value(Comparator.NONE, BigDecimal("92"), "mg/dL", Locale.ENGLISH))
        assertEquals("< 5,5 mmol/L", TrendText.value(Comparator.LT, BigDecimal("5.5"), "mmol/L", pt))
        assertEquals("7", TrendText.value(Comparator.NONE, BigDecimal("7"), "", Locale.ENGLISH))
        assertEquals(R.string.trend_unplotted_unit, TrendText.reason(UnplottedReason.UNIT_NOT_IN_CATALOGUE))
        assertEquals(R.string.trend_unplotted_value, TrendText.reason(UnplottedReason.VALUE_NOT_CONVERTIBLE))
        assertEquals("trends_analyte_glucose", TrendsTags.analyte("glucose"))
        assertEquals("trend_row_p1", TrendsTags.row("p1"))
        assertEquals("trend_unplotted_u1", TrendsTags.unplotted("u1"))
        assertEquals("lab_trend_glucose", TrendsTags.link("glucose"))
    }

    @Test
    fun searchFoldsCaseAndAccentsOverEveryName() {
        val open = TrendsUiState.Open(Load.Ready(TrendSamples.list))
        assertEquals(TrendSamples.list, open.visible)
        assertEquals(listOf("glucose"), open.copy(query = "GLICÉMIA").visible.map { it.analyte.id })
        assertEquals(listOf("glucose"), open.copy(query = "glucose").visible.map { it.analyte.id })
        assertEquals(emptyList<Any>(), open.copy(query = "zzz").visible)
        assertEquals(emptyList<Any>(), TrendsUiState.Open(Load.Loading, "glu").visible)
    }

    @Test
    fun theListReducerSearchesRetriesAndLoads() {
        val open = TrendsUiState.Open()
        assertEquals(open.copy(query = "x"), TrendsReducer.reduce(open, TrendsEvent.Search("x")))
        val ready = TrendsReducer.reduce(open, TrendsLoaded(Load.Ready(TrendSamples.list)))
        assertEquals(Load.Ready(TrendSamples.list), (ready as TrendsUiState.Open).items)
        assertEquals(Load.Loading, (TrendsReducer.reduce(ready, TrendsEvent.Retry) as TrendsUiState.Open).items)
        assertEquals(TrendsUiState.Closed, TrendsReducer.reduce(TrendsUiState.Closed, TrendsLoaded(Load.Failed)))
    }

    @Test
    fun theTrendReducerLoadsSelectsAndKeepsOnlyAStillPresentSelection() {
        val ready = TrendDetailReducer.reduce(TrendDetailUiState.Loading, TrendLoaded(TrendSamples.sameRange))
        assertEquals(TrendDetailUiState.Ready(TrendSamples.sameRange), ready)
        val selected = TrendDetailReducer.reduce(ready, TrendDetailEvent.Select("p2"))
        assertEquals("p2", (selected as TrendDetailUiState.Ready).selectedId)
        assertNull((TrendDetailReducer.reduce(selected, TrendDetailEvent.Select("p2")) as TrendDetailUiState.Ready).selectedId)
        assertEquals("p2", (TrendDetailReducer.reduce(selected, TrendLoaded(TrendSamples.sameRange)) as TrendDetailUiState.Ready).selectedId)
        assertNull((TrendDetailReducer.reduce(selected, TrendLoaded(TrendSamples.single)) as TrendDetailUiState.Ready).selectedId)
        assertEquals(TrendDetailUiState.Missing, TrendDetailReducer.reduce(ready, TrendLoaded(null)))
        assertEquals(TrendDetailUiState.Missing, TrendDetailReducer.reduce(ready, TrendLoaded(TrendSamples.trend())))
        assertEquals(TrendDetailUiState.Ready(TrendSamples.onlyUnplotted), TrendDetailReducer.reduce(ready, TrendLoaded(TrendSamples.onlyUnplotted)))
        val failed = TrendDetailReducer.reduce(ready, TrendLoaded(null, failed = true))
        assertEquals(TrendDetailUiState.Failed, failed)
        assertEquals(TrendDetailUiState.Loading, TrendDetailReducer.reduce(failed, TrendDetailEvent.Retry))
        assertEquals(ready, TrendDetailReducer.reduce(ready, TrendDetailEvent.Retry))
        assertEquals(TrendDetailUiState.Loading, TrendDetailReducer.reduce(TrendDetailUiState.Loading, TrendDetailEvent.Select("p1")))
    }

    private val listActions: Arb<TrendsAction> = Arb.choice(
        Arb.string(0..3).map { TrendsEvent.Search(it) },
        Arb.constant(TrendsEvent.Retry),
        Arb.element(Load.Loading, Load.Failed, Load.Ready(TrendSamples.list)).map { TrendsLoaded(it) },
    )

    private val detailActions: Arb<TrendDetailAction> = Arb.choice(
        Arb.element("p1", "p2", "x").map { TrendDetailEvent.Select(it) },
        Arb.constant(TrendDetailEvent.Retry),
        Arb.element(TrendLoaded(TrendSamples.sameRange), TrendLoaded(null), TrendLoaded(null, failed = true)),
    )

    @Test
    fun closedIsTerminalForBothReducers(): Unit = runBlocking {
        checkAll(Arb.list(listActions, 0..12)) { actions ->
            assertEquals(TrendsUiState.Closed, actions.fold<TrendsAction, TrendsUiState>(TrendsUiState.Closed, TrendsReducer::reduce))
        }
        checkAll(Arb.list(detailActions, 0..12)) { actions ->
            assertEquals(TrendDetailUiState.Closed, actions.fold<TrendDetailAction, TrendDetailUiState>(TrendDetailUiState.Closed, TrendDetailReducer::reduce))
        }
    }
}
