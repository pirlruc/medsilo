package com.pirlruc.medsilo.ui.records

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.captureRoboImage
import com.pirlruc.medsilo.data.files.ImportFailure
import com.pirlruc.medsilo.domain.record.MediaType
import com.pirlruc.medsilo.domain.record.RecordDetails
import com.pirlruc.medsilo.domain.record.RecordQuery
import com.pirlruc.medsilo.domain.record.RecordType
import com.pirlruc.medsilo.ui.theme.MedsiloTheme
import java.time.LocalDate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * CUI-TEST-001 goldens for the records screens: loading, empty, error, dark theme, and large font.
 * Goldens live in app/src/test/screenshots; testDebugUnitTest verifies them (roborazzi.test.verify).
 * Re-record with `./gradlew :app:recordRoborazziDebug -Proborazzi.test.verify=false`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], application = Application::class, qualifiers = "w360dp-h740dp-xhdpi")
class RecordsScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private fun snap(name: String, dark: Boolean = false, fontScale: Float = 1f, content: @Composable () -> Unit) {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                MedsiloTheme(darkTheme = dark) { content() }
            }
        }
        compose.onRoot().captureRoboImage("$name.png")
    }

    private val visit = RecordSamples.record(
        tags = listOf("synthetic", "annual"),
        notes = "Synthetic note for a screenshot.",
        attachments = listOf(RecordSamples.attachment("a1", name = "synthetic-report.pdf"), RecordSamples.attachment("a2", type = MediaType.JPEG, name = null)),
    )
    private val leave = RecordSamples.record("r2", "Synthetic sick leave", RecordSamples.DAY - 9, RecordDetails.SickLeave(RecordSamples.DAY - 6), provider = null)
    private val vaccine = RecordSamples.record("r3", "Synthetic vaccine", RecordSamples.DAY - 40, RecordDetails.Vaccine("2nd dose", "LOT-0000"))
    private val ready = RecordsListUiState(records = Load.Ready(listOf(visit, leave, vaccine)), tags = listOf("annual", "synthetic"))

    private fun list(state: RecordsListUiState) = @Composable { RecordsListScreen("Synthetic", state, {}, {}, {}, {}) }

    private fun detail(state: RecordDetailUiState) = @Composable { RecordDetailScreen(state, {}, {}, {}, {}, {}, {}, {}) }

    private fun edit(state: RecordEditUiState, isNew: Boolean = true) = @Composable { RecordEditScreen(state, isNew, {}, {}) }

    private val thumb: Bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF5A8FCB.toInt()) }
    private val detailReady = RecordDetailUiState(record = Load.Ready(visit), thumbnails = mapOf("a2" to thumb), notice = DetailNotice.Added(duplicate = true))
    private val form = RecordForm(
        type = RecordType.CONSULTATION,
        title = "Synthetic check-up",
        dateEpochDay = RecordSamples.DAY,
        text = mapOf(FormField.PROVIDER to "Example Clinic", FormField.SPECIALTY to "General practice"),
        tags = listOf("synthetic"),
    )

    @Test
    fun listLoading() = snap("records_list_loading", content = list(RecordsListUiState()))

    @Test
    fun listEmpty() = snap("records_list_empty", content = list(RecordsListUiState(records = Load.Ready(emptyList()))))

    @Test
    fun listNoMatches() = snap(
        "records_list_no_matches",
        content = list(RecordsListUiState(query = RecordQuery("zzz", setOf(RecordType.EXAM)), records = Load.Ready(emptyList()))),
    )

    @Test
    fun listError() = snap("records_list_error", content = list(RecordsListUiState(records = Load.Failed)))

    @Test
    fun listContent() = snap("records_list_content", content = list(ready))

    @Test
    fun listDark() = snap("records_list_dark", dark = true, content = list(ready))

    @Test
    fun listLargeFont() = snap("records_list_large_font", fontScale = 2f, content = list(ready))

    @Test
    fun detailFromAppointment() = snap(
        "record_detail_from_appointment",
        content = @Composable {
            RecordDetailScreen(RecordDetailUiState(record = Load.Ready(vaccine)), {}, {}, {}, {}, {}, {}, {}, visit = VisitLink(LocalDate.of(2026, 12, 9)) {})
        },
    )

    @Test
    fun detailLoading() = snap("record_detail_loading", content = detail(RecordDetailUiState()))

    @Test
    fun detailNoFiles() = snap("record_detail_empty", content = detail(RecordDetailUiState(record = Load.Ready(vaccine))))

    @Test
    fun detailError() = snap(
        "record_detail_error",
        content = detail(RecordDetailUiState(record = Load.Ready(visit), notice = DetailNotice.ImportFailed(ImportFailure.UNSUPPORTED_TYPE))),
    )

    @Test
    fun detailLoadFailed() = snap("record_detail_load_failed", content = detail(RecordDetailUiState(record = Load.Failed)))

    @Test
    fun detailContent() = snap("record_detail_content", content = detail(detailReady))

    @Test
    fun detailDark() = snap("record_detail_dark", dark = true, content = detail(detailReady.copy(importing = true, notice = null)))

    @Test
    fun detailLargeFont() = snap("record_detail_large_font", fontScale = 2f, content = detail(detailReady))

    @Test
    fun editLoading() = snap("record_edit_loading", content = edit(RecordEditUiState(form, loading = true), isNew = false))

    @Test
    fun editEmpty() = snap("record_edit_empty", content = edit(RecordEditUiState(RecordForm(dateEpochDay = RecordSamples.DAY))))

    @Test
    fun editError() = snap(
        "record_edit_error",
        content = edit(RecordEditUiState(RecordForm(type = RecordType.SICK_LEAVE, dateEpochDay = RecordSamples.DAY, endEpochDay = RecordSamples.DAY - 1), showIssues = true, failed = true)),
    )

    @Test
    fun editContent() = snap("record_edit_content", content = edit(RecordEditUiState(form, knownTags = listOf("annual")), isNew = false))

    @Test
    fun editDark() = snap("record_edit_dark", dark = true, content = edit(RecordEditUiState(form)))

    @Test
    fun editLargeFont() = snap("record_edit_large_font", fontScale = 2f, content = edit(RecordEditUiState(form)))

    @Test
    fun editVisitUnlinked() = snap("record_edit_visit_unlinked", content = edit(RecordEditUiState(form, saving = false, unlinkedId = "visit")))

    @Test
    fun viewerPdfPage() {
        val page = Bitmap.createBitmap(360, 480, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFFFFFFFF.toInt()) }
        snap("attachment_viewer_pdf", content = { AttachmentViewerScreen(AttachmentViewerUiState(ViewerContent.Pdf(3, 1, page), MediaType.PDF), {}, {}) })
    }

    @Test
    fun viewerError() = snap("attachment_viewer_error", content = { AttachmentViewerScreen(AttachmentViewerUiState(ViewerContent.Failed), {}, {}) })
}
