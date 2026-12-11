package com.pirlruc.medsilo.ui.records.lab

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import com.pirlruc.medsilo.data.ocr.ScanFailure
import com.pirlruc.medsilo.domain.lab.Comparator
import com.pirlruc.medsilo.domain.lab.LabIssue
import com.pirlruc.medsilo.domain.record.MediaType
import com.pirlruc.medsilo.domain.record.RecordDetails
import com.pirlruc.medsilo.domain.record.RecordIssue
import com.pirlruc.medsilo.ui.records.Load
import com.pirlruc.medsilo.ui.records.RecordDetailScreen
import com.pirlruc.medsilo.ui.records.RecordDetailUiState
import com.pirlruc.medsilo.ui.records.RecordSamples
import com.pirlruc.medsilo.ui.records.RecordsTags
import com.pirlruc.medsilo.ui.theme.MedsiloTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Every lab control is reached by its test tag and sends its event (CUI-A11Y-001, CUI-ARCH-001). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], application = Application::class, qualifiers = "w411dp-h2400dp")
class LabScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<Any>()
    private var done = 0

    private fun show(content: @Composable () -> Unit) = compose.setContent { MedsiloTheme(darkTheme = false) { content() } }

    private fun screen(state: LabReviewUiState, editing: Boolean = false) = show { LabReviewScreen(state, editing, { calls += it }) { done += 1 } }

    private fun click(tag: String) {
        compose.onNodeWithTag(tag).performClick()
        compose.waitForIdle()
    }

    private fun clickInDialog(tag: String) {
        compose.onNodeWithTag(tag).performClick()
        compose.waitForIdle()
    }

    private fun exists(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true).assertExists()

    private fun none(tag: String) = compose.onAllNodesWithTag(tag).assertCountEquals(0)

    private val form = LabRows.fromReport("r1", "a1", LabSamples.mixed, RecordSamples.record())

    @Test
    fun processingShowsPagesAndCancels() {
        screen(LabReviewUiState.Processing(1, 3))
        exists(LabTags.PROCESSING)
        click(LabTags.CANCEL)
        assertEquals(listOf<Any>(LabReviewEvent.Cancel), calls)
    }

    @Test
    fun processingWithoutPagesIsIndeterminate() {
        screen(LabReviewUiState.Processing())
        exists(LabTags.PROCESSING)
    }

    @Test
    fun noTextOffersHandEntryAndBack() {
        screen(LabReviewUiState.NoText)
        click(LabTags.ADD_BY_HAND)
        click(LabTags.LEAVE)
        none(LabTags.RETRY)
        assertEquals(listOf<Any>(LabReviewEvent.AddByHand, LabReviewEvent.Cancel), calls)
    }

    @Test
    fun failuresRetryAndGoneOnlyGoesBack() {
        screen(LabReviewUiState.Failed(ScanFailure.UNREADABLE))
        click(LabTags.RETRY)
        click(RecordsTags.BACK)
        assertEquals(listOf<Any>(LabReviewEvent.Retry, LabReviewEvent.Cancel), calls)
    }

    @Test
    fun goneHasNoRetry() {
        screen(LabReviewUiState.Gone, editing = true)
        exists(LabTags.GONE)
        none(LabTags.RETRY)
    }

    @Test
    fun aWipedReviewLeavesDirectly() {
        screen(LabReviewUiState.Closed)
        exists(LabTags.CLOSED)
        none(LabTags.LEAVE)
        click(RecordsTags.BACK)
        assertEquals(1, done)
        assertTrue(calls.isEmpty())
    }

    @Test
    fun savedAndLeftLeaveAndLoadingWaits() {
        screen(LabReviewUiState.Saved)
        compose.waitForIdle()
        assertEquals(1, done)
    }

    @Test
    fun leftLeaves() {
        screen(LabReviewUiState.Left)
        compose.waitForIdle()
        assertEquals(1, done)
    }

    @Test
    fun loadingShowsProgress() {
        screen(LabReviewUiState.Loading, editing = true)
        exists(RecordsTags.LOADING)
        assertEquals(0, done)
    }

    @Test
    fun everyRowControlSendsItsEvent() {
        screen(LabReviewUiState.Review(form))
        exists(LabTags.row(2))
        click(LabTags.accept(1))
        click(LabTags.analyte(2))
        click(LabTags.comparator(0))
        click(LabTags.unitPicker(0))
        click(LabTags.remove(2))
        assertEquals(
            listOf<Any>(
                LabReviewEvent.ToggleAccept(1),
                LabReviewEvent.OpenPicker(LabPicker.Analyte(2)),
                LabReviewEvent.OpenPicker(LabPicker.Comparators(0)),
                LabReviewEvent.OpenPicker(LabPicker.Units(0)),
                LabReviewEvent.Remove(2),
            ),
            calls,
        )
        // The state here is fixed, so a field may also report its old text back; only the typed changes matter.
        compose.onNodeWithTag(LabTags.name(2)).performTextReplacement("x")
        compose.onNodeWithTag(LabTags.value(0)).performTextReplacement("1")
        compose.onNodeWithTag(LabTags.unit(0)).performTextReplacement("L")
        compose.onNodeWithTag(LabTags.low(0)).performTextReplacement("6")
        compose.onNodeWithTag(LabTags.high(0)).performTextReplacement("9")
        val typed = listOf(
            LabReviewEvent.SetName(2, "x"),
            LabReviewEvent.SetValue(0, "1"),
            LabReviewEvent.SetUnit(0, "L"),
            LabReviewEvent.SetLow(0, "6"),
            LabReviewEvent.SetHigh(0, "9"),
        )
        assertTrue(calls.containsAll(typed))
    }

    @Test
    fun formControlsSendTheirEvents() {
        val offers = form.copy(date = HeaderOffer(RecordSamples.DAY, false), lab = HeaderOffer("Synthetic Lab", true))
        screen(LabReviewUiState.Review(offers))
        click(LabTags.USE_DATE)
        click(LabTags.USE_LAB)
        click(LabTags.ADD_ROW)
        click(LabTags.INDEX_TOGGLE)
        exists(LabTags.DISCLAIMER)
        click(LabTags.CONFIRM)
        click(LabTags.CANCEL)
        assertEquals(
            listOf<Any>(
                LabReviewEvent.SetUseDate(true),
                LabReviewEvent.SetUseLab(false),
                LabReviewEvent.AddRow,
                LabReviewEvent.SetIndexText(false),
                LabReviewEvent.Confirm,
                LabReviewEvent.Cancel,
            ),
            calls,
        )
    }

    @Test
    fun bannersIssuesAndAnEmptyFormShow() {
        val broken = form.copy(
            rows = emptyList(),
            truncated = true,
            message = LabMessage.ATTACHMENT_GONE,
            batchIssues = setOf(LabIssue.TOO_MANY_ROWS),
            recordIssues = setOf(RecordIssue.DATE_OUT_OF_RANGE),
        )
        screen(LabReviewUiState.Review(broken), editing = true)
        exists(LabTags.TRUNCATED)
        exists(LabTags.BATCH_ISSUES)
        exists(LabTags.NO_ROWS)
        click(LabTags.MESSAGE_DISMISS)
        assertEquals(listOf<Any>(LabReviewEvent.DismissMessage), calls)
    }

    @Test
    fun anInvalidAcceptedRowShowsItsIssuesAndBlocksConfirm() {
        val invalid = LabRows.editRow(form, LabReviewEvent.SetValue(0, "abc"))
        screen(LabReviewUiState.Review(invalid.copy(attachmentId = null)))
        exists(LabTags.issues(0))
        none(LabTags.issues(1))
        none(LabTags.INDEX_TOGGLE)
        compose.onNodeWithTag(LabTags.CONFIRM).assertIsNotEnabled()
    }

    @Test
    fun savingBlocksInput() {
        screen(LabReviewUiState.Saving(form.copy(picker = LabPicker.Units(0), confirmDiscard = true)))
        exists(LabTags.SAVING)
        compose.onNodeWithTag(LabTags.CONFIRM).assertIsNotEnabled()
        compose.onNodeWithTag(LabTags.CANCEL).assertIsNotEnabled()
        none(LabTags.PICKER)
        click(RecordsTags.BACK)
        assertEquals(listOf<Any>(LabReviewEvent.Cancel), calls)
    }

    @Test
    fun discardAsksFirst() {
        screen(LabReviewUiState.Review(form.copy(confirmDiscard = true)))
        clickInDialog(RecordsTags.CONFIRM_YES)
        clickInDialog(RecordsTags.CONFIRM_NO)
        assertEquals(listOf<Any>(LabReviewEvent.Discard, LabReviewEvent.KeepEditing), calls)
    }

    @Test
    fun theAnalytePickerSearchesAndPicks() {
        screen(LabReviewUiState.Review(form.copy(picker = LabPicker.Analyte(2, "potas"))))
        compose.onNodeWithTag(LabTags.PICKER_SEARCH).performTextReplacement("potass")
        clickInDialog(LabTags.option("potassium"))
        clickInDialog(LabTags.PICKER_NONE)
        clickInDialog(LabTags.PICKER_CLOSE)
        click(RecordsTags.BACK)
        assertEquals(
            listOf<Any>(
                LabReviewEvent.PickAnalyte(2, "potassium", "Potassium"),
                LabReviewEvent.PickAnalyte(2, null, ""),
                LabReviewEvent.ClosePicker,
                LabReviewEvent.ClosePicker,
            ),
            calls.filterNot { it is LabReviewEvent.SetPickerQuery },
        )
        assertTrue(LabReviewEvent.SetPickerQuery("potass") in calls)
    }

    @Test
    fun theAnalytePickerSaysWhenNothingMatches() {
        screen(LabReviewUiState.Review(form.copy(picker = LabPicker.Analyte(0, "zzzz"))))
        exists(LabTags.PICKER_NONE)
        none(LabTags.option("glucose"))
    }

    @Test
    fun theUnitPickerOffersTheTestsUnits() {
        screen(LabReviewUiState.Review(form.copy(picker = LabPicker.Units(0))))
        clickInDialog(LabTags.option("unit_0"))
        assertEquals(listOf<Any>(LabReviewEvent.SetUnit(0, "mg/dL")), calls)
    }

    @Test
    fun theUnitPickerOfAnUnmatchedRowHasNoUnits() {
        screen(LabReviewUiState.Review(form.copy(picker = LabPicker.Units(2))))
        exists(LabTags.PICKER)
        none(LabTags.option("unit_0"))
    }

    @Test
    fun theComparatorPickerSetsTheComparator() {
        screen(LabReviewUiState.Review(form.copy(picker = LabPicker.Comparators(0))))
        clickInDialog(LabTags.option("lt"))
        assertEquals(listOf<Any>(LabReviewEvent.SetComparator(0, Comparator.LT)), calls)
    }

    @Test
    fun aPickerForAGoneRowShowsNothing() {
        screen(LabReviewUiState.Review(form.copy(picker = LabPicker.Units(9))))
        none(LabTags.PICKER)
    }

    private val panel = RecordSamples.record(
        details = RecordDetails.LabPanel,
        attachments = listOf(RecordSamples.attachment("a1", type = MediaType.PNG)),
    )

    private fun detail(state: RecordDetailUiState) = show {
        RecordDetailScreen(state, {}, {}, {}, {}, {}, { calls += "lab:$it" }, {})
    }

    @Test
    fun theRecordShowsItsLabValuesAndOpensTheReview() {
        val rows = listOf(
            LabSamples.stored(0, value = "120"),
            LabSamples.stored(1, "potassium", "K", "4.2", "mmol/L", null),
            LabSamples.stored(2, null, "Synthetic marker", "0.5", "", LabSamples.range("1", null), Comparator.LT),
        )
        detail(RecordDetailUiState(record = Load.Ready(panel), labResults = rows))
        exists(LabTags.result(2))
        exists(LabTags.DISCLAIMER)
        click(LabTags.EDIT_VALUES)
        click(LabTags.read("a1"))
        assertEquals(listOf<Any>("lab:null", "lab:a1"), calls)
    }

    @Test
    fun aLabPanelWithoutValuesSaysSoAndOtherRecordsHideTheSection() {
        detail(RecordDetailUiState(record = Load.Ready(panel)))
        exists(LabTags.RESULTS_EMPTY)
        none(LabTags.EDIT_VALUES)
    }

    @Test
    fun otherRecordsWithoutValuesHaveNoLabSection() {
        detail(RecordDetailUiState(record = Load.Ready(RecordSamples.record())))
        none(LabTags.RESULTS)
    }
}
