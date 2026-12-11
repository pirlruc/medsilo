package com.pirlruc.medsilo.ui.records.lab

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.captureRoboImage
import com.pirlruc.medsilo.data.ocr.ScanFailure
import com.pirlruc.medsilo.domain.lab.Comparator
import com.pirlruc.medsilo.domain.record.MediaType
import com.pirlruc.medsilo.domain.record.RecordDetails
import com.pirlruc.medsilo.ui.records.Load
import com.pirlruc.medsilo.ui.records.RecordDetailScreen
import com.pirlruc.medsilo.ui.records.RecordDetailUiState
import com.pirlruc.medsilo.ui.records.RecordSamples
import com.pirlruc.medsilo.ui.theme.MedsiloTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * CUI-TEST-001 goldens for the lab review and the record's lab section, from synthetic rows only.
 * Re-record with `./gradlew :app:recordRoborazziDebug -Proborazzi.test.verify=false`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], application = Application::class, qualifiers = "w360dp-h740dp-xhdpi")
class LabScreenshotTest {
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

    private fun review(state: LabReviewUiState, editing: Boolean = false) = @Composable { LabReviewScreen(state, editing, {}, {}) }

    private val mixed = LabRows.fromReport("r1", "a1", LabSamples.mixed, RecordSamples.record(provider = null)).let {
        // The unmatched row shows its note chips first, so the golden carries the review cues.
        it.copy(rows = listOf(it.rows[2], it.rows[1], it.rows[0]))
    }

    private val panel = RecordSamples.record(
        title = "Synthetic blood test",
        details = RecordDetails.LabPanel,
        attachments = listOf(RecordSamples.attachment("a1", type = MediaType.PNG, name = "synthetic-lab-report.png")),
        provider = "Synthetic Lab",
    )
    private val stored = listOf(
        LabSamples.stored(0, value = "112"),
        LabSamples.stored(1, "hemoglobin", "Hemoglobina", "13.5", "g/dL", LabSamples.range("12.0", "16.0")),
        LabSamples.stored(2, "cholesterol_total", "Colesterol", "185", "mg/dL", LabSamples.range(null, "200", highOpen = true)),
        LabSamples.stored(3, null, "Synthetic marker", "0.5", "U/L", LabSamples.range("1", null), Comparator.LT),
    )

    @Test
    fun processing() = snap("lab_review_processing", content = review(LabReviewUiState.Processing(2, 3)))

    @Test
    fun noText() = snap("lab_review_no_text", content = review(LabReviewUiState.NoText))

    @Test
    fun failed() = snap("lab_review_failed", content = review(LabReviewUiState.Failed(ScanFailure.TIMEOUT)))

    @Test
    fun closed() = snap("lab_review_closed", content = review(LabReviewUiState.Closed))

    @Test
    fun reviewMixed() = snap("lab_review_content", content = review(LabReviewUiState.Review(mixed.copy(truncated = true))))

    @Test
    fun reviewDark() = snap("lab_review_dark", dark = true, content = review(LabReviewUiState.Review(mixed)))

    @Test
    fun reviewLargeFont() = snap("lab_review_large_font", fontScale = 2f, content = review(LabReviewUiState.Review(mixed)))

    @Test
    fun reviewError() = snap(
        "lab_review_error",
        content = review(LabReviewUiState.Review(LabRows.editRow(mixed, LabReviewEvent.SetValue(2, "9O")).copy(message = LabMessage.LOCKED))),
    )

    @Test
    fun analytePicker() = snap("lab_review_picker", content = review(LabReviewUiState.Review(mixed.copy(picker = LabPicker.Analyte(0, "col")))))

    @Test
    fun saving() = snap("lab_review_saving", content = review(LabReviewUiState.Saving(LabRows.fromStored("r1", stored)), editing = true))

    @Test
    fun detailLabSection() = snap(
        "record_detail_lab",
        content = { RecordDetailScreen(RecordDetailUiState(record = Load.Ready(panel), labResults = stored), {}, {}, {}, {}, {}, {}, {}) },
    )

    @Test
    fun detailLabEmpty() = snap(
        "record_detail_lab_empty",
        content = { RecordDetailScreen(RecordDetailUiState(record = Load.Ready(panel)), {}, {}, {}, {}, {}, {}, {}) },
    )
}
