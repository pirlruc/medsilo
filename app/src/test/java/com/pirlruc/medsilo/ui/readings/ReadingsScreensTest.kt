package com.pirlruc.medsilo.ui.readings

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import com.pirlruc.medsilo.data.GlucoseSetting
import com.pirlruc.medsilo.data.ReadingWindow
import com.pirlruc.medsilo.domain.reading.GlucoseContext
import com.pirlruc.medsilo.domain.reading.GlucoseUnit
import com.pirlruc.medsilo.domain.reading.ReadingKind
import com.pirlruc.medsilo.ui.records.Load
import com.pirlruc.medsilo.ui.records.RecordsTags
import com.pirlruc.medsilo.ui.theme.MedsiloTheme
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "w411dp-h2400dp")
class ReadingsScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private val events = mutableListOf<ReadingsEvent>()
    private val nav = mutableListOf<String>()
    private val navigation = ReadingsNavigation(
        add = { nav += "add:$it" },
        edit = { kind, id -> nav += "edit:$kind:$id" },
        importFile = { nav += "file" },
        importHealth = { nav += "health" },
        back = { nav += "back" },
    )

    private fun view(kind: ReadingKind = ReadingKind.GLUCOSE, truncated: Boolean = false) = ReadingsViews.of(
        kind,
        ReadingWindow(ReadingSamples.glucoseWeek + ReadingSamples.pressures + ReadingSamples.weights, truncated),
        GlucoseSetting.DEFAULT,
    )

    private val today = LocalDate.of(2026, 3, 4).toEpochDay()

    private fun show(initial: ReadingsUiState): (ReadingsUiState) -> Unit {
        var state by mutableStateOf(initial)
        compose.setContent { MedsiloTheme { ReadingsScreen(state, { events += it }, navigation) } }
        return { state = it }
    }

    private fun click(tag: String) {
        compose.onNodeWithTag(ReadingsTags.LIST).performScrollToNode(hasTestTag(tag))
        compose.onNodeWithTag(tag).performClick()
    }

    /** A text field whose state the test does not update re-sends its old text; only the order of [expected] matters. */
    private fun <T> assertInOrder(expected: List<T>, actual: List<T>) {
        var at = 0
        actual.forEach { if (at < expected.size && it == expected[at]) at += 1 }
        assertEquals("$expected in $actual", expected.size, at)
    }

    @Test
    fun theGlucoseOverviewSendsEveryAction() {
        show(ReadingsUiState.Open(view = Load.Ready(view()), openDay = today, imports = listOf(ReadingSamples.batch)))
        listOf(
            ReadingsTags.kind(ReadingKind.BLOOD_PRESSURE),
            ReadingsTags.days(7),
            ReadingsTags.SETTINGS,
            ReadingsTags.RANGE_INFO,
            ReadingsTags.day(today),
            ReadingsTags.delete("g1"),
            ReadingsTags.undo("b1"),
        ).forEach(::click)
        listOf(ReadingsTags.IMPORT_FILE, ReadingsTags.IMPORT_HEALTH, ReadingsTags.edit("g1"), RecordsTags.BACK).forEach(::click)
        compose.onNodeWithTag(ReadingsTags.ADD).performClick()
        compose.onNodeWithTag(ReadingsTags.STATS).assertExists()
        compose.onNodeWithTag(ReadingsTags.CHART).assertExists()
        compose.onNodeWithTag(ReadingsTags.DISCLAIMER).assertExists()
        assertEquals(
            listOf(
                ReadingsEvent.SelectKind(ReadingKind.BLOOD_PRESSURE),
                ReadingsEvent.SelectDays(7),
                ReadingsEvent.OpenSettings,
                ReadingsEvent.OpenInfo,
                ReadingsEvent.ToggleDay(today),
                ReadingsEvent.AskDelete("g1"),
                ReadingsEvent.AskUndo("b1", 1),
            ),
            events,
        )
        assertEquals(listOf("file", "health", "edit:GLUCOSE:g1", "back", "add:GLUCOSE"), nav)
    }

    @Test
    fun importedReadingsCannotBeEditedAndOtherKindsListEveryDay() {
        val set = show(ReadingsUiState.Open(view = Load.Ready(view()), openDay = today - 2))
        compose.onNodeWithTag(ReadingsTags.reading("g5")).assertExists()
        compose.onNodeWithTag(ReadingsTags.edit("g5")).assertDoesNotExist()
        set(ReadingsUiState.Open(kind = ReadingKind.BLOOD_PRESSURE, view = Load.Ready(view(ReadingKind.BLOOD_PRESSURE, truncated = true))))
        compose.onNodeWithTag(ReadingsTags.TRUNCATED).assertExists()
        compose.onNodeWithTag(ReadingsTags.reading("p3")).assertExists()
        compose.onNodeWithTag(ReadingsTags.STATS).assertDoesNotExist()
        compose.onNodeWithTag(ReadingsTags.IMPORT_FILE).assertDoesNotExist()
        compose.onNodeWithTag(ReadingsTags.SETTINGS).assertDoesNotExist()
    }

    @Test
    fun confirmationsNoticesAndTheInfoDialog() {
        val set = show(ReadingsUiState.Open(view = Load.Ready(view()), confirm = ReadingsConfirm.Delete("g1"), notice = ReadingsNotice.Deleted))
        compose.onNodeWithTag(RecordsTags.CONFIRM_YES).performClick()
        compose.onNodeWithTag(RecordsTags.CONFIRM_NO).performClick()
        compose.onNodeWithTag(ReadingsTags.NOTICE_DISMISS).performClick()
        set(ReadingsUiState.Open(view = Load.Ready(view()), confirm = ReadingsConfirm.Undo("b1", 3), notice = ReadingsNotice.Undone(3)))
        compose.onNodeWithTag(RecordsTags.CONFIRM_YES).performClick()
        listOf(ReadingsNotice.NotFound, ReadingsNotice.Failed).forEach { notice ->
            set(ReadingsUiState.Open(view = Load.Ready(view()), notice = notice))
            compose.onNodeWithTag(ReadingsTags.NOTICE).assertExists()
        }
        set(ReadingsUiState.Open(view = Load.Ready(view()), panel = ReadingsPanel.Info))
        compose.onNodeWithTag(ReadingsTags.INFO_CLOSE).performClick()
        assertEquals(
            listOf(ReadingsEvent.Confirm, ReadingsEvent.DismissConfirm, ReadingsEvent.DismissNotice, ReadingsEvent.Confirm, ReadingsEvent.ClosePanel),
            events,
        )
    }

    @Test
    fun theSettingsPanelIsEditedInWindow() {
        val set = show(ReadingsUiState.Open(panel = ReadingsPanel.Settings(SettingsForm(GlucoseUnit.MG_DL, "70", "180"))))
        compose.onNodeWithTag(ReadingsTags.unit(GlucoseUnit.MMOL_L)).performClick()
        compose.onNodeWithTag(ReadingsTags.PANEL_LOW).performTextReplacement("80")
        compose.onNodeWithTag(ReadingsTags.PANEL_HIGH).performTextReplacement("170")
        compose.onNodeWithTag(ReadingsTags.PANEL_SAVE).performClick()
        compose.onNodeWithTag(ReadingsTags.PANEL_CANCEL).performClick()
        set(ReadingsUiState.Open(panel = ReadingsPanel.Settings(SettingsForm(GlucoseUnit.MG_DL, "1", "0", invalid = true))))
        compose.onNodeWithTag(ReadingsTags.PANEL_INVALID).assertExists()
        assertInOrder(
            listOf(ReadingsEvent.SetUnit(GlucoseUnit.MMOL_L), ReadingsEvent.SetLow("80"), ReadingsEvent.SetHigh("170"), ReadingsEvent.SaveSettings, ReadingsEvent.ClosePanel),
            events,
        )
    }

    @Test
    fun loadingFailedEmptyAndClosed() {
        val set = show(ReadingsUiState.Open())
        compose.onNodeWithTag(RecordsTags.LOADING).assertExists()
        set(ReadingsUiState.Open(view = Load.Failed))
        compose.onNodeWithTag(RecordsTags.RETRY).performClick()
        set(ReadingsUiState.Open(view = Load.Ready(ReadingsViews.of(ReadingKind.WEIGHT, ReadingWindow(emptyList(), false), GlucoseSetting.DEFAULT))))
        compose.onNodeWithTag(ReadingsTags.EMPTY).assertExists()
        set(ReadingsUiState.Closed)
        compose.onNodeWithTag(ReadingsTags.CLOSED).assertExists()
        compose.onNodeWithTag(ReadingsTags.ADD).assertDoesNotExist()
        assertEquals(listOf<ReadingsEvent>(ReadingsEvent.Retry), events)
    }

    private val editEvents = mutableListOf<ReadingEditEvent>()

    private fun edit(initial: ReadingEditUiState, kind: ReadingKind = ReadingKind.GLUCOSE): (ReadingEditUiState) -> Unit {
        var state by mutableStateOf(initial)
        compose.setContent { MedsiloTheme { ReadingEditScreen(state, kind, editing = false, onEvent = { editEvents += it }) { nav += "back" } } }
        return { state = it }
    }

    private val clock = EditClock(ReadingSamples.NOW, ReadingSamples.ZONE)

    @Test
    fun theFormSendsValuesChoicesAndSave() {
        val form = ReadingForms.blank(ReadingKind.GLUCOSE, clock, GlucoseSetting.DEFAULT)
        edit(ReadingEditUiState.Editing(form, emptySet()))
        compose.onNodeWithTag(ReadingsTags.EDIT_VALUE).performTextReplacement("96")
        compose.onNodeWithTag(ReadingsTags.unit(GlucoseUnit.MMOL_L)).performClick()
        compose.onNodeWithTag(ReadingsTags.context(GlucoseContext.FASTING)).performClick()
        compose.onNodeWithTag(ReadingsTags.EDIT_TIME).performClick()
        compose.onNodeWithTag(ReadingsTags.TIME_OK).performClick()
        compose.onNodeWithTag(ReadingsTags.EDIT_TIME).performClick()
        compose.onNodeWithTag(ReadingsTags.TIME_CANCEL).performClick()
        compose.onNodeWithTag(ReadingsTags.EDIT_DATE).performClick()
        compose.onNodeWithTag(RecordsTags.DATE_OK).performClick()
        compose.onNodeWithTag(ReadingsTags.EDIT_SAVE).performClick()
        assertEquals(
            listOf(
                ReadingEditEvent.SetValue("96"),
                ReadingEditEvent.SetUnit("mmol/L"),
                ReadingEditEvent.SetContext(GlucoseContext.FASTING),
                ReadingEditEvent.SetTime(12 * 60),
                ReadingEditEvent.SetDate(form.epochDay),
                ReadingEditEvent.Save,
            ),
            editEvents,
        )
    }

    @Test
    fun pressureHasTwoFieldsAndIssuesShowAfterSave() {
        val form = ReadingForms.blank(ReadingKind.BLOOD_PRESSURE, clock, GlucoseSetting.DEFAULT).copy(value = "120", value2 = "130", showIssues = true)
        val set = edit(ReadingEditUiState.Editing(form, ReadingForms.issues(form, clock), EditMessage.LOCKED), ReadingKind.BLOOD_PRESSURE)
        compose.onNodeWithTag(ReadingsTags.EDIT_ISSUES).assertExists()
        compose.onNodeWithTag(ReadingsTags.EDIT_DISMISS).performClick()
        compose.onNodeWithTag(ReadingsTags.EDIT_VALUE2).performTextReplacement("80")
        compose.onNodeWithTag(ReadingsTags.context(GlucoseContext.FASTING)).assertDoesNotExist()
        set(ReadingEditUiState.Saving(form))
        compose.onNodeWithTag(ReadingsTags.EDIT_SAVING).assertExists()
        set(ReadingEditUiState.Missing)
        compose.onNodeWithTag(ReadingsTags.EDIT_MISSING).assertExists()
        set(ReadingEditUiState.Closed)
        compose.onNodeWithTag(ReadingsTags.CLOSED).assertExists()
        set(ReadingEditUiState.Loading)
        compose.onNodeWithTag(RecordsTags.BACK).performClick()
        assertInOrder(listOf(ReadingEditEvent.DismissMessage, ReadingEditEvent.SetValue2("80")), editEvents)
        assertEquals(listOf("back"), nav)
    }
}
