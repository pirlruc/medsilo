package com.pirlruc.medsilo.ui.records

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.pirlruc.medsilo.data.files.ImportFailure
import com.pirlruc.medsilo.domain.record.MediaType
import com.pirlruc.medsilo.domain.record.RecordDetails
import com.pirlruc.medsilo.domain.record.RecordIssue
import com.pirlruc.medsilo.domain.record.RecordQuery
import com.pirlruc.medsilo.domain.record.RecordType
import com.pirlruc.medsilo.ui.theme.MedsiloTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Every control is reached by its test tag (CUI-A11Y-001, APP-I18N-002). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], application = Application::class, qualifiers = "w411dp-h1600dp")
class RecordsScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<Any>()

    private fun show(content: @Composable () -> Unit) = compose.setContent { MedsiloTheme(darkTheme = false) { content() } }

    private fun tag(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true)

    private fun click(tag: String) = compose.onNodeWithTag(tag).performClick()

    private fun edit(state: RecordEditUiState, isNew: Boolean = true) = show {
        RecordEditScreen(state, isNew, { calls += it }, { calls += "back" })
    }

    private val form = RecordForm(dateEpochDay = RecordSamples.DAY)

    private fun viewerOf(state: () -> AttachmentViewerUiState) = show { AttachmentViewerScreen(state(), { calls += it }, { calls += "back" }) }

    private fun list(state: RecordsListUiState) = show {
        RecordsListScreen("Synthetic", state, { calls += it }, { calls += "open:$it" }, { calls += "add" }, { calls += "back" })
    }

    @Test
    fun listLoadingThenErrorRetries() {
        var state by mutableStateOf(RecordsListUiState())
        show { RecordsListScreen("Synthetic", state, { calls += it }, {}, {}, {}) }
        tag(RecordsTags.LOADING).assertExists()
        state = state.copy(records = Load.Failed)
        click(RecordsTags.RETRY)
        assertEquals(listOf<Any>(RecordsListEvent.Retry), calls)
    }

    @Test
    fun emptyListInvitesAFirstRecord() {
        list(RecordsListUiState(records = Load.Ready(emptyList())))
        tag(RecordsTags.EMPTY).assertExists()
        compose.onAllNodesWithTag(RecordsTags.CLEAR_FILTERS).assertCountEquals(0)
        click(RecordsTags.ADD)
        click(RecordsTags.BACK)
        assertEquals(listOf<Any>("add", "back"), calls)
    }

    @Test
    fun filteredEmptyListOffersToClear() {
        list(RecordsListUiState(query = RecordQuery(text = "x"), records = Load.Ready(emptyList())))
        tag(RecordsTags.NO_MATCHES).assertExists()
        compose.onAllNodesWithTag(RecordsTags.CLEAR_FILTERS)[1].performScrollTo().performClick()
        compose.onAllNodesWithTag(RecordsTags.CLEAR_FILTERS)[0].performScrollTo().performClick()
        assertEquals(listOf<Any>(RecordsListEvent.ClearFilters, RecordsListEvent.ClearFilters), calls)
    }

    @Test
    fun listRowsAndFiltersEmitEvents() {
        val leave = RecordSamples.record("r2", "Synthetic leave", details = RecordDetails.SickLeave(RecordSamples.DAY + 2), provider = null)
        val visit = RecordSamples.record(tags = listOf("synthetic"), attachments = listOf(RecordSamples.attachment("a1")))
        val bare = RecordSamples.record("r3", details = RecordDetails.SickLeave(null))
        list(RecordsListUiState(records = Load.Ready(listOf(visit, leave, bare)), tags = listOf("synthetic", "other"), query = RecordQuery(tags = setOf("synthetic"))))
        click(RecordsTags.row("r2"))
        click(RecordsTags.typeChip(RecordType.EXAM))
        click(RecordsTags.tagChip(1))
        compose.onNodeWithTag(RecordsTags.SEARCH).performTextInput("c")
        assertEquals(
            listOf("open:r2", RecordsListEvent.ToggleType(RecordType.EXAM), RecordsListEvent.ToggleTag("other"), RecordsListEvent.Search("c")),
            calls,
        )
    }

    @Test
    fun dateRangeDialogsPickClearAndCancel() {
        list(RecordsListUiState(query = RecordQuery(fromEpochDay = 100, toEpochDay = 200), records = Load.Ready(emptyList())))
        click(RecordsTags.FROM)
        click(RecordsTags.DATE_OK)
        click(RecordsTags.TO)
        click(RecordsTags.DATE_OK)
        click(RecordsTags.FROM)
        click(RecordsTags.DATE_CLEAR)
        click(RecordsTags.TO)
        click(RecordsTags.DATE_CLEAR)
        click(RecordsTags.TO)
        click(RecordsTags.DATE_CANCEL)
        assertEquals(
            listOf<Any>(RecordsListEvent.SetFrom(100), RecordsListEvent.SetTo(200), RecordsListEvent.SetFrom(null), RecordsListEvent.SetTo(null)),
            calls,
        )
    }

    @Test
    fun okWithoutADayOnlyCloses() {
        list(RecordsListUiState(records = Load.Ready(emptyList())))
        click(RecordsTags.FROM)
        click(RecordsTags.DATE_OK)
        compose.onAllNodesWithTag(RecordsTags.DATE_DIALOG).assertCountEquals(0)
        assertTrue(calls.isEmpty())
    }

    private fun detail(state: RecordDetailUiState) = show {
        RecordDetailScreen(
            state,
            { calls += it },
            { calls += "edit" },
            { calls += "file:$it" },
            { calls += "pick" },
            { calls += "photo" },
            { calls += "lab:$it" },
            { calls += "back" },
        )
    }

    @Test
    fun detailLoadingFailedAndMissing() {
        detail(RecordDetailUiState())
        tag(RecordsTags.LOADING).assertExists()
        compose.onAllNodesWithTag(RecordsTags.EDIT).assertCountEquals(0)
    }

    @Test
    fun detailFailedRetries() {
        detail(RecordDetailUiState(record = Load.Failed))
        click(RecordsTags.RETRY)
        assertEquals(listOf<Any>(RecordDetailEvent.Retry), calls)
    }

    @Test
    fun detailMissing() {
        detail(RecordDetailUiState(record = Load.Ready(null)))
        tag(RecordsTags.MISSING).assertExists()
    }

    @Test
    fun detailShowsFactsFilesAndActions() {
        val pdf = RecordSamples.attachment("a1")
        val image = RecordSamples.attachment("a2", type = MediaType.JPEG, name = null)
        val pending = RecordSamples.attachment("a3", type = MediaType.PNG)
        val record = RecordSamples.record(tags = listOf("synthetic"), notes = "Synthetic note", attachments = listOf(pdf, image, pending))
        val thumb = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        detail(RecordDetailUiState(record = Load.Ready(record), thumbnails = mapOf("a2" to thumb), importing = true, notice = DetailNotice.Added(true)))
        tag(RecordsTags.IMPORTING).assertExists()
        compose.onNodeWithTag(RecordsTags.ADD_FILE).assertIsNotEnabled()
        click(RecordsTags.EDIT)
        click(RecordsTags.DELETE)
        click(RecordsTags.attachment("a1"))
        click(RecordsTags.removeAttachment("a2"))
        click(RecordsTags.NOTICE_DISMISS)
        assertEquals(
            listOf("edit", RecordDetailEvent.RequestDelete, "file:a1", RecordDetailEvent.RequestRemove("a2"), RecordDetailEvent.DismissNotice),
            calls,
        )
    }

    @Test
    fun detailFileButtonsAndFailureNotice() {
        val record = RecordSamples.record(details = RecordDetails.Exam("Synthetic scan"))
        detail(RecordDetailUiState(record = Load.Ready(record), notice = DetailNotice.ImportFailed(ImportFailure.TOO_LARGE)))
        tag(RecordsTags.NOTICE).assertExists()
        click(RecordsTags.ADD_FILE)
        click(RecordsTags.TAKE_PHOTO)
        click(RecordsTags.BACK)
        assertEquals(listOf<Any>("pick", "photo", "back"), calls)
    }

    @Test
    fun detailFactsOfEveryType() {
        var details: RecordDetails by mutableStateOf(RecordDetails.Other)
        show { RecordDetailScreen(RecordDetailUiState(record = Load.Ready(RecordSamples.record(details = details))), {}, {}, {}, {}, {}, {}, {}) }
        listOf(
            RecordDetails.Vaccine("1st dose", "LOT-1"),
            RecordDetails.Consultation(null, null),
            RecordDetails.LabPanel,
            RecordDetails.SickLeave(RecordSamples.DAY + 1),
        ).forEach {
            details = it
            compose.waitForIdle()
            tag(RecordsTags.DETAIL).assertExists()
        }
    }

    @Test
    fun confirmDialogsForRecordAndFile() {
        var confirm: DetailConfirm by mutableStateOf(DetailConfirm.DeleteRecord)
        show { RecordDetailScreen(RecordDetailUiState(record = Load.Ready(RecordSamples.record()), confirm = confirm), { calls += it }, {}, {}, {}, {}, {}, {}) }
        click(RecordsTags.CONFIRM_YES)
        confirm = DetailConfirm.RemoveAttachment("a1")
        click(RecordsTags.CONFIRM_NO)
        assertEquals(listOf<Any>(RecordDetailEvent.Confirm, RecordDetailEvent.DismissConfirm), calls)
    }

    @Test
    fun editLoadingAndMissingHideSave() {
        edit(RecordEditUiState(form, loading = true))
        tag(RecordsTags.LOADING).assertExists()
        compose.onAllNodesWithTag(RecordsTags.SAVE).assertCountEquals(0)
    }

    @Test
    fun editMissing() {
        edit(RecordEditUiState(form, missing = true), isNew = false)
        tag(RecordsTags.MISSING).assertExists()
    }

    @Test
    fun editFieldsEmitEvents() {
        edit(RecordEditUiState(form.copy(tags = listOf("synthetic")), knownTags = listOf("other")))
        compose.onNodeWithTag(RecordsTags.field(FormField.TITLE)).performTextInput("T")
        compose.onNodeWithTag(RecordsTags.field(FormField.SPECIALTY)).performScrollTo().performTextInput("S")
        click(RecordsTags.typeOption(RecordType.VACCINE))
        click(RecordsTags.tag(0))
        click(RecordsTags.suggestion(0))
        click(RecordsTags.ADD_TAG)
        compose.onNodeWithTag(RecordsTags.field(FormField.TAG_INPUT)).performScrollTo().performImeAction()
        click(RecordsTags.SAVE)
        click(RecordsTags.DATE)
        click(RecordsTags.DATE_OK)
        compose.onAllNodesWithTag(RecordsTags.DATE_CLEAR).assertCountEquals(0)
        click(RecordsTags.DATE)
        click(RecordsTags.DATE_CANCEL)
        assertEquals(
            listOf(
                RecordEditEvent.SetText(FormField.TITLE, "T"),
                RecordEditEvent.SetText(FormField.SPECIALTY, "S"),
                RecordEditEvent.SetType(RecordType.VACCINE),
                RecordEditEvent.RemoveTag("synthetic"),
                RecordEditEvent.AddSuggested("other"),
                RecordEditEvent.AddTag,
                RecordEditEvent.AddTag,
                RecordEditEvent.Save,
                RecordEditEvent.SetDate(RecordSamples.DAY),
            ),
            // The state here is fixed, so a text field echoes its reset as an empty edit; those are not taps.
            calls.filterNot { it is RecordEditEvent.SetText && it.value.isEmpty() },
        )
    }

    @Test
    fun editTypeFieldsIssuesAndFailure() {
        val issues = RecordForm(type = RecordType.EXAM, dateEpochDay = 0, tags = List(21) { "t$it" })
        edit(RecordEditUiState(issues, showIssues = true, failed = true, saving = true), isNew = false)
        tag(RecordsTags.ISSUES).assertExists()
        tag(RecordsTags.field(FormField.EXAM_KIND)).assertExists()
        compose.onNodeWithTag(RecordsTags.SAVE).assertIsNotEnabled()
        click(RecordsTags.SAVE_FAILED_DISMISS)
        assertEquals(listOf<Any>(RecordEditEvent.DismissError), calls)
        assertTrue(RecordIssue.TITLE_EMPTY in RecordEditUiState(issues, showIssues = true).issues)
    }

    @Test
    fun editSickLeaveEndDialog() {
        edit(RecordEditUiState(form.copy(type = RecordType.SICK_LEAVE, endEpochDay = RecordSamples.DAY + 1)))
        click(RecordsTags.END)
        click(RecordsTags.DATE_OK)
        click(RecordsTags.END)
        click(RecordsTags.DATE_CLEAR)
        click(RecordsTags.END)
        click(RecordsTags.DATE_CANCEL)
        assertEquals(listOf<Any>(RecordEditEvent.SetEnd(RecordSamples.DAY + 1), RecordEditEvent.SetEnd(null)), calls)
    }

    @Test
    fun editOtherTypesHaveNoExtraFields() {
        var type by mutableStateOf(RecordType.LAB_PANEL)
        show { RecordEditScreen(RecordEditUiState(form.copy(type = type)), true, {}, {}) }
        listOf(RecordType.OTHER, RecordType.VACCINE).forEach {
            type = it
            compose.waitForIdle()
            tag(RecordsTags.FORM).assertExists()
        }
        compose.onAllNodesWithTag(RecordsTags.END).assertCountEquals(0)
    }

    @Test
    fun viewerStates() {
        var state by mutableStateOf(AttachmentViewerUiState())
        viewerOf { state }
        tag(RecordsTags.LOADING).assertExists()
        state = AttachmentViewerUiState(ViewerContent.Missing)
        tag(RecordsTags.MISSING).assertExists()
        state = AttachmentViewerUiState(ViewerContent.Failed)
        click(RecordsTags.RETRY)
        state = AttachmentViewerUiState(ViewerContent.Image(Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888)))
        tag(RecordsTags.VIEWER_IMAGE).assertExists()
        click(RecordsTags.BACK)
        assertEquals(listOf<Any>(AttachmentViewerEvent.Retry, "back"), calls)
    }

    @Test
    fun viewerPdfPagesNavigate() {
        var state by mutableStateOf(AttachmentViewerUiState(ViewerContent.Pdf(3, 1, Bitmap.createBitmap(10, 14, Bitmap.Config.ARGB_8888)), MediaType.PDF))
        viewerOf { state }
        tag(RecordsTags.VIEWER_PAGE).assertExists()
        click(RecordsTags.VIEWER_PREV)
        click(RecordsTags.VIEWER_NEXT)
        state = AttachmentViewerUiState(ViewerContent.Pdf(1, 0, null))
        tag(RecordsTags.LOADING).assertExists()
        compose.onNodeWithTag(RecordsTags.VIEWER_PREV).assertIsNotEnabled()
        compose.onNodeWithTag(RecordsTags.VIEWER_NEXT).assertIsNotEnabled()
        assertEquals(listOf<Any>(AttachmentViewerEvent.PreviousPage, AttachmentViewerEvent.NextPage), calls)
    }
}
