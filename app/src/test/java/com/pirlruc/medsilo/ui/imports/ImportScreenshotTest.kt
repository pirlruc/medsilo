package com.pirlruc.medsilo.ui.imports

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.captureRoboImage
import com.pirlruc.medsilo.data.health.HealthAvailability
import com.pirlruc.medsilo.domain.reading.GlucoseUnit
import com.pirlruc.medsilo.domain.reading.ReadingKind
import com.pirlruc.medsilo.domain.reading.ReadingSource
import com.pirlruc.medsilo.domain.reading.csv.CsvHints
import com.pirlruc.medsilo.domain.reading.csv.CsvNeed
import com.pirlruc.medsilo.ui.theme.MedsiloTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * CUI-TEST-001 goldens for the import screen: a preview that needs a unit or a date order, one with skipped rows,
 * done, and Health Connect available, not supported and "How this works". Synthetic values only.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], application = Application::class, qualifiers = "w360dp-h740dp-xhdpi")
class ImportScreenshotTest {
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

    private val actions = ImportActions({}, {}, {}, {})

    private fun screen(state: ImportUiState) = @Composable { ImportScreen(state, "Synthetic Person", {}, actions) }

    private val file = ImportUiState(ImportOrigin.FILE)
    private val health = ImportUiState(ImportOrigin.HEALTH_CONNECT)

    @Test
    fun fileStart() = snap("import_file_start", content = screen(file))

    @Test
    fun needsUnit() = snap("import_needs_unit", content = screen(file.copy(step = ImportStep.Preview(ImportSamples.summary(needs = setOf(CsvNeed.UNIT))))))

    @Test
    fun needsOrder() = snap(
        "import_needs_order",
        content = screen(file.copy(step = ImportStep.Preview(ImportSamples.summary(needs = setOf(CsvNeed.UNIT, CsvNeed.DATE_ORDER)), CsvHints(GlucoseUnit.MG_DL)))),
    )

    @Test
    fun previewSkipped() = snap("import_preview_skipped", content = screen(file.copy(step = ImportStep.Preview(ImportSamples.summary(source = ReadingSource.CSV_LIBREVIEW)))))

    @Test
    fun done() = snap("import_done", content = screen(file.copy(step = ImportStep.Done(12, 3, "b1"))))

    @Test
    fun failed() = snap("import_failed", content = screen(file.copy(step = ImportStep.Failed(ImportFailure.NOT_RECOGNISED))))

    @Test
    fun healthAvailable() = snap(
        "import_health_available",
        content = screen(health.copy(health = HealthPanel(HealthAvailability.AVAILABLE, setOf(ReadingKind.GLUCOSE), declined = mapOf(ReadingKind.WEIGHT to 2)))),
    )

    @Test
    fun healthNotSupported() = snap("import_health_not_supported", content = screen(health.copy(health = HealthPanel(HealthAvailability.NOT_SUPPORTED))))

    @Test
    fun healthHow() = snap("import_health_how", content = screen(health.copy(health = HealthPanel(HealthAvailability.AVAILABLE, showHow = true))))

    @Test
    fun healthPreview() = snap(
        "import_health_preview",
        content = screen(health.copy(step = ImportStep.Preview(ImportSamples.summary(source = ReadingSource.HEALTH_CONNECT, kind = ReadingKind.GLUCOSE).copy(truncated = true)))),
    )

    @Test
    fun dark() = snap("import_dark", dark = true, content = screen(file.copy(step = ImportStep.Preview(ImportSamples.summary()))))

    @Test
    fun largeFont() = snap(
        "import_large_font",
        fontScale = 1.5f,
        content = screen(health.copy(health = HealthPanel(HealthAvailability.AVAILABLE, setOf(ReadingKind.WEIGHT)))),
    )
}
