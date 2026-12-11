package com.pirlruc.medsilo.ui.readings

import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.data.BatchDeleteResult
import com.pirlruc.medsilo.data.DeleteResult
import com.pirlruc.medsilo.data.GlucoseSetting
import com.pirlruc.medsilo.data.ReadingWindow
import com.pirlruc.medsilo.data.SettingSaveResult
import com.pirlruc.medsilo.domain.chart.ChartBand
import com.pirlruc.medsilo.domain.reading.GlucoseContext
import com.pirlruc.medsilo.domain.reading.GlucoseRange
import com.pirlruc.medsilo.domain.reading.GlucoseUnit
import com.pirlruc.medsilo.domain.reading.ReadingIssue
import com.pirlruc.medsilo.domain.reading.ReadingKind
import com.pirlruc.medsilo.domain.reading.ReadingSource
import com.pirlruc.medsilo.ui.records.Load
import io.kotest.property.Arb
import io.kotest.property.arbitrary.choice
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingsLogicTest {
    private val pt = Locale.forLanguageTag("pt-PT")
    private val en = Locale.ENGLISH
    private val mmol = GlucoseSetting(GlucoseUnit.MMOL_L, GlucoseRange.DEFAULT)

    @Test
    fun everyEnumHasItsText() {
        assertEquals(3, ReadingKind.entries.map(ReadingsText::kind).toSet().size)
        assertEquals(5, GlucoseContext.entries.map(ReadingsText::context).toSet().size)
        assertEquals(4, ReadingSource.entries.map(ReadingsText::source).toSet().size)
        assertEquals(R.string.reading_issue_other, ReadingsText.issue(ReadingIssue.TOO_MANY_ROWS))
        assertEquals(7, ReadingIssue.entries.map(ReadingsText::issue).toSet().size)
    }

    @Test
    fun valuesAreShownInTheDisplayUnitAndAsEntered() {
        val (g1, g2) = ReadingSamples.glucoseWeek
        assertEquals("96 mg/dL", ReadingsText.value(g1, GlucoseUnit.MG_DL, en))
        assertEquals("5,3 mmol/L", ReadingsText.value(g1, GlucoseUnit.MMOL_L, pt))
        assertEquals("130 mg/dL", ReadingsText.value(g2, GlucoseUnit.MG_DL, en))
        assertTrue(ReadingsText.convertedFrom(g2, GlucoseUnit.MG_DL))
        assertFalse(ReadingsText.convertedFrom(g1, GlucoseUnit.MG_DL))
        assertFalse(ReadingsText.convertedFrom(ReadingSamples.weights[0], GlucoseUnit.MG_DL))
        assertEquals("7.2 mmol/L", ReadingsText.entered(g2, en))
        assertEquals("121/79 mmHg", ReadingsText.value(ReadingSamples.pressures[0], GlucoseUnit.MG_DL, en))
        assertEquals("72,4 kg", ReadingsText.value(ReadingSamples.weights[0], GlucoseUnit.MG_DL, pt))
        val odd = ReadingSamples.glucose("x", 1, "5", unit = "g/L")
        assertEquals("5 g/L", ReadingsText.value(odd, GlucoseUnit.MG_DL, en))
    }

    @Test
    fun theRangeIsShownAsEnteredOrConverted() {
        assertEquals("70–180 mg/dL", ReadingsText.range(GlucoseRange.DEFAULT, GlucoseUnit.MG_DL, en))
        assertEquals("3,9–10 mmol/L", ReadingsText.range(GlucoseRange.DEFAULT, GlucoseUnit.MMOL_L, pt))
        val mmolRange = GlucoseRange(BigDecimal("4.0"), BigDecimal("8.5"), GlucoseUnit.MMOL_L)
        assertEquals("4–8.5 mmol/L", ReadingsText.range(mmolRange, GlucoseUnit.MMOL_L, en))
        assertEquals("72–153 mg/dL", ReadingsText.range(mmolRange, GlucoseUnit.MG_DL, en))
    }

    @Test
    fun timesDatesAndPercentages() {
        val at = ReadingSamples.NOW.plusSeconds(2 * 3_600 + 5 * 60)
        assertEquals("14:05", ReadingsText.time(at, 0, pt))
        assertEquals("15:05", ReadingsText.time(at, 3_600, pt))
        assertTrue(ReadingsText.date(ReadingSamples.NOW, ReadingSamples.ZONE, en).contains("2026"))
        assertEquals("12,5", ReadingsText.percent(BigDecimal("12.50"), pt))
        assertEquals("", ReadingsText.percent(null, pt))
        assertEquals("readings_kind_blood_pressure", ReadingsTags.kind(ReadingKind.BLOOD_PRESSURE))
        assertEquals("readings_unit_mmol_l", ReadingsTags.unit(GlucoseUnit.MMOL_L))
        assertEquals("reading_context_fasting", ReadingsTags.context(GlucoseContext.FASTING))
        assertEquals(listOf("readings_days_7", "readings_day_1", "reading_r", "reading_edit_r", "reading_delete_r", "import_batch_b", "import_undo_b"), listOf(ReadingsTags.days(7), ReadingsTags.day(1), ReadingsTags.reading("r"), ReadingsTags.edit("r"), ReadingsTags.delete("r"), ReadingsTags.batch("b"), ReadingsTags.undo("b")))
    }

    @Test
    fun theWindowRunsFromMidnightDaysAgoToMidnightTomorrow() {
        val bounds = ReadingsViews.bounds(7, ReadingSamples.NOW, ReadingSamples.ZONE)
        val today = LocalDate.of(2026, 3, 4)
        assertEquals(today.minusDays(6).atStartOfDay(ReadingSamples.ZONE).toInstant().toEpochMilli(), bounds.fromMs)
        assertEquals(today.plusDays(1).atStartOfDay(ReadingSamples.ZONE).toInstant().toEpochMilli(), bounds.toMs)
    }

    @Test
    fun aGlucoseViewHasStatsDaysAndABand() {
        val view = ReadingsViews.of(ReadingKind.GLUCOSE, ReadingWindow(ReadingSamples.glucoseWeek + ReadingSamples.weights, true), GlucoseSetting.DEFAULT)
        assertEquals(5, view.count)
        assertTrue(view.truncated)
        val stats = requireNotNull(view.stats)
        assertEquals(5, stats.count)
        assertEquals(1, stats.below)
        assertEquals(1, stats.above)
        assertEquals(3, view.days.size)
        assertEquals(listOf("g1", "g2"), view.days.first().readings.map { it.id })
        assertTrue(view.days.all { it.summary != null })
        assertNotEquals(ChartBand.None, view.chart.band)
    }

    @Test
    fun pressureAndWeightViewsHaveNoStats() {
        val bp = ReadingsViews.of(ReadingKind.BLOOD_PRESSURE, ReadingWindow(ReadingSamples.pressures, false), GlucoseSetting.DEFAULT)
        assertNull(bp.stats)
        assertEquals(2, bp.chart.series.size)
        assertTrue(bp.days.all { it.summary == null })
        val weight = ReadingsViews.of(ReadingKind.WEIGHT, ReadingWindow(ReadingSamples.weights, false), GlucoseSetting.DEFAULT)
        assertEquals(2, weight.count)
        assertEquals(1, weight.chart.series.size)
    }

    private fun ready(kind: ReadingKind = ReadingKind.GLUCOSE) = ReadingsViews.of(kind, ReadingWindow(ReadingSamples.glucoseWeek, false), GlucoseSetting.DEFAULT)

    private val open = ReadingsUiState.Open(view = Load.Ready(ready()))

    private fun reduce(state: ReadingsUiState, vararg actions: ReadingsAction) = actions.fold(state, ReadingsReducer::reduce) as ReadingsUiState.Open

    @Test
    fun kindAndWindowChangesReloadAndStaleViewsAreDropped() {
        val bp = reduce(open, ReadingsEvent.SelectKind(ReadingKind.BLOOD_PRESSURE))
        assertEquals(Load.Loading, bp.view)
        assertEquals(bp, reduce(bp, ReadingsEvent.SelectKind(ReadingKind.BLOOD_PRESSURE)))
        assertEquals(bp, reduce(bp, ReadingsResult.ViewLoaded(ReadingKind.GLUCOSE, 30, Load.Ready(ready()))))
        val loaded = reduce(bp, ReadingsResult.ViewLoaded(ReadingKind.BLOOD_PRESSURE, 30, Load.Ready(ready()), mmol))
        assertEquals(mmol, loaded.setting)
        val week = reduce(loaded, ReadingsEvent.SelectDays(7))
        assertEquals(7, week.days)
        assertEquals(week, reduce(week, ReadingsEvent.SelectDays(7)))
        assertEquals(week, reduce(week, ReadingsEvent.SelectDays(365)))
        assertEquals(mmol, reduce(week, ReadingsResult.ViewLoaded(ReadingKind.BLOOD_PRESSURE, 7, Load.Failed)).setting)
    }

    @Test
    fun daysOpenAndCloseAndRetryRereads() {
        val day = reduce(open, ReadingsEvent.ToggleDay(5))
        assertEquals(5L, day.openDay)
        assertNull(reduce(day, ReadingsEvent.ToggleDay(5)).openDay)
        assertEquals(open, reduce(open, ReadingsEvent.Retry))
        val failed = open.copy(view = Load.Failed)
        assertEquals(1, reduce(failed, ReadingsEvent.Retry).generation)
    }

    @Test
    fun deletesAndUndosAreConfirmedAndRunOneAtATime() {
        val asked = reduce(open, ReadingsEvent.AskDelete("g1"))
        assertEquals(ReadingsConfirm.Delete("g1"), asked.confirm)
        assertEquals(open, reduce(asked, ReadingsEvent.DismissConfirm))
        val busy = reduce(asked, ReadingsEvent.Confirm)
        assertTrue(busy.busy)
        assertNull(busy.confirm)
        assertEquals(busy, reduce(busy, ReadingsEvent.AskDelete("g2")))
        assertEquals(busy, reduce(busy, ReadingsEvent.AskUndo("b1", 1)))
        assertEquals(busy, reduce(busy, ReadingsEvent.Confirm))
        assertEquals(open, reduce(open, ReadingsEvent.Confirm))
        assertEquals(ReadingsNotice.Deleted, reduce(busy, ReadingsResult.DeleteDone(DeleteResult.Deleted)).notice)
        assertEquals(ReadingsNotice.NotFound, reduce(busy, ReadingsResult.DeleteDone(DeleteResult.NotFound)).notice)
        assertEquals(ReadingsNotice.Failed, reduce(busy, ReadingsResult.DeleteDone(DeleteResult.Locked)).notice)
        assertEquals(ReadingsNotice.Failed, reduce(busy, ReadingsResult.DeleteDone(null)).notice)
        val undo = reduce(open, ReadingsEvent.AskUndo("b1", 1), ReadingsEvent.Confirm)
        assertEquals(ReadingsNotice.Undone(1), reduce(undo, ReadingsResult.UndoDone(BatchDeleteResult.Deleted(1))).notice)
        val failed = reduce(undo, ReadingsResult.UndoDone(BatchDeleteResult.Locked))
        assertEquals(ReadingsNotice.Failed, failed.notice)
        assertFalse(failed.busy)
        assertNull(reduce(failed, ReadingsEvent.DismissNotice).notice)
        assertEquals(listOf(ReadingSamples.batch), reduce(open, ReadingsResult.ImportsLoaded(listOf(ReadingSamples.batch))).imports)
    }

    @Test
    fun theSettingsPanelConvertsChecksAndSaves() {
        val panel = reduce(open, ReadingsEvent.OpenSettings)
        assertEquals(ReadingsPanel.Settings(SettingsForm(GlucoseUnit.MG_DL, "70", "180")), panel.panel)
        assertEquals(panel, reduce(panel, ReadingsEvent.SelectKind(ReadingKind.WEIGHT)))
        val mmolForm = reduce(panel, ReadingsEvent.SetUnit(GlucoseUnit.MMOL_L))
        assertEquals(SettingsForm(GlucoseUnit.MMOL_L, "3.9", "10"), (mmolForm.panel as ReadingsPanel.Settings).form)
        val bad = reduce(mmolForm, ReadingsEvent.SetLow("12"), ReadingsEvent.SaveSettings)
        assertTrue((bad.panel as ReadingsPanel.Settings).form.invalid)
        val fixed = reduce(bad, ReadingsEvent.SetLow("4,0"))
        assertFalse((fixed.panel as ReadingsPanel.Settings).form.invalid)
        val saving = reduce(fixed, ReadingsEvent.SetHigh("8.5"), ReadingsEvent.SaveSettings)
        assertTrue((saving.panel as ReadingsPanel.Settings).form.saving)
        assertEquals(saving, reduce(saving, ReadingsEvent.SetLow("1")))
        val saved = reduce(saving, ReadingsResult.SettingSaved(SettingSaveResult.Saved))
        assertNull(saved.panel)
        assertEquals(GlucoseSetting(GlucoseUnit.MMOL_L, GlucoseRange(BigDecimal("4.0"), BigDecimal("8.5"), GlucoseUnit.MMOL_L)), saved.setting)
        val refused = reduce(saving, ReadingsResult.SettingSaved(SettingSaveResult.Invalid))
        assertTrue((refused.panel as ReadingsPanel.Settings).form.invalid)
        assertEquals(ReadingsNotice.Failed, reduce(saving, ReadingsResult.SettingSaved(null)).notice)
        assertEquals(open, reduce(open, ReadingsResult.SettingSaved(SettingSaveResult.Saved)))
        assertNull(reduce(panel, ReadingsEvent.ClosePanel).panel)
        assertEquals(panel, reduce(panel, ReadingsEvent.Retry))
    }

    @Test
    fun theInfoPanelOpensAndCloses() {
        val info = reduce(open, ReadingsEvent.OpenInfo)
        assertEquals(ReadingsPanel.Info, info.panel)
        assertNull(reduce(info, ReadingsEvent.ClosePanel).panel)
        assertEquals(info, reduce(info, ReadingsEvent.SetLow("1")))
    }

    @Test
    fun settingFormsRoundTripAndRefuseNonsense() {
        assertEquals(SettingsForm(GlucoseUnit.MMOL_L, "3.9", "10"), SettingsForms.of(mmol))
        val stored = GlucoseSetting(GlucoseUnit.MMOL_L, GlucoseRange(BigDecimal("4.0"), BigDecimal("8.5"), GlucoseUnit.MMOL_L))
        assertEquals(SettingsForm(GlucoseUnit.MMOL_L, "4", "8.5"), SettingsForms.of(stored))
        assertNull(SettingsForms.setting(SettingsForm(GlucoseUnit.MG_DL, "x", "180")))
        assertNull(SettingsForms.setting(SettingsForm(GlucoseUnit.MG_DL, "70", "")))
        assertNull(SettingsForms.setting(SettingsForm(GlucoseUnit.MG_DL, "180", "70")))
        assertEquals("abc", SettingsForms.convert("abc", GlucoseUnit.MG_DL, GlucoseUnit.MMOL_L))
        assertEquals("100", SettingsForms.convert("100", GlucoseUnit.MG_DL, GlucoseUnit.MG_DL))
    }

    private val actions: Arb<ReadingsAction> = Arb.choice(
        Arb.element(
            ReadingsEvent.Confirm, ReadingsEvent.DismissConfirm, ReadingsEvent.OpenSettings, ReadingsEvent.SaveSettings,
            ReadingsEvent.OpenInfo, ReadingsEvent.ClosePanel, ReadingsEvent.DismissNotice, ReadingsEvent.Retry,
            ReadingsEvent.AskDelete("g1"), ReadingsEvent.AskUndo("b1", 1), ReadingsEvent.SelectDays(7), ReadingsEvent.ToggleDay(1),
            ReadingsResult.DeleteDone(DeleteResult.Deleted), ReadingsResult.UndoDone(null), ReadingsResult.SettingSaved(SettingSaveResult.Saved),
        ),
        Arb.element(ReadingKind.entries).map { ReadingsEvent.SelectKind(it) },
        Arb.string(0..4).map { ReadingsEvent.SetLow(it) },
    )

    @Test
    fun closedIsTerminal(): Unit = runBlocking {
        checkAll(Arb.list(actions, 0..15)) { sequence ->
            assertEquals(ReadingsUiState.Closed, sequence.fold<ReadingsAction, ReadingsUiState>(ReadingsUiState.Closed, ReadingsReducer::reduce))
        }
    }
}
