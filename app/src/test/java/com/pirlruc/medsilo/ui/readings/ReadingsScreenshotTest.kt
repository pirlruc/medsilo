package com.pirlruc.medsilo.ui.readings

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.captureRoboImage
import com.pirlruc.medsilo.data.GlucoseSetting
import com.pirlruc.medsilo.data.ReadingWindow
import com.pirlruc.medsilo.domain.reading.GlucoseRange
import com.pirlruc.medsilo.domain.reading.GlucoseUnit
import com.pirlruc.medsilo.domain.reading.ReadingKind
import com.pirlruc.medsilo.ui.records.Load
import com.pirlruc.medsilo.ui.theme.MedsiloTheme
import java.time.LocalDate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * CUI-TEST-001 goldens for the readings screens: glucose against the display range in mg/dL and mmol/L, blood
 * pressure, an open day, the settings panel, manual entry with issues, dark and large font. Synthetic values only.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], application = Application::class, qualifiers = "w360dp-h740dp-xhdpi")
class ReadingsScreenshotTest {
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

    private val navigation = ReadingsNavigation({}, { _, _ -> }, {}, {}, {})
    private val mmol = GlucoseSetting(GlucoseUnit.MMOL_L, GlucoseRange.DEFAULT)
    private val all = ReadingSamples.glucoseWeek + ReadingSamples.pressures + ReadingSamples.weights

    private fun open(kind: ReadingKind = ReadingKind.GLUCOSE, setting: GlucoseSetting = GlucoseSetting.DEFAULT, openDay: Long? = null) = ReadingsUiState.Open(
        kind = kind,
        setting = setting,
        view = Load.Ready(ReadingsViews.of(kind, ReadingWindow(all, false), setting)),
        imports = listOf(ReadingSamples.batch),
        openDay = openDay,
    )

    private fun screen(state: ReadingsUiState) = @Composable { ReadingsScreen(state, {}, navigation) }

    @Test
    fun glucoseMgdl() = snap("readings_glucose_mgdl", content = screen(open()))

    @Test
    fun glucoseMmol() = snap("readings_glucose_mmol", content = screen(open(setting = mmol)))

    @Test
    fun openDay() {
        val view = ReadingsViews.of(ReadingKind.GLUCOSE, ReadingWindow(ReadingSamples.glucoseWeek.take(2), false), GlucoseSetting.DEFAULT)
        val day = LocalDate.of(2026, 3, 4).toEpochDay()
        snap("readings_day_open", content = screen(ReadingsUiState.Open(view = Load.Ready(view), openDay = day, notice = ReadingsNotice.Deleted)))
    }

    @Test
    fun bloodPressure() = snap("readings_blood_pressure", content = screen(open(ReadingKind.BLOOD_PRESSURE)))

    @Test
    fun settingsPanel() = snap(
        "readings_settings",
        content = screen(open().copy(panel = ReadingsPanel.Settings(SettingsForm(GlucoseUnit.MMOL_L, "3.9", "2", invalid = true)))),
    )

    @Test
    fun empty() = snap("readings_empty", content = screen(ReadingsUiState.Open(kind = ReadingKind.WEIGHT, view = Load.Ready(ReadingsViews.of(ReadingKind.WEIGHT, ReadingWindow(emptyList(), false), GlucoseSetting.DEFAULT)))))

    @Test
    fun closed() = snap("readings_closed", content = screen(ReadingsUiState.Closed))

    @Test
    fun dark() = snap("readings_dark", dark = true, content = screen(open()))

    @Test
    fun largeFont() = snap("readings_large_font", fontScale = 1.5f, content = screen(open(ReadingKind.WEIGHT)))

    private val clock = EditClock(ReadingSamples.NOW, ReadingSamples.ZONE)

    @Test
    fun manualEntryWithIssues() {
        val form = ReadingForms.blank(ReadingKind.BLOOD_PRESSURE, clock, GlucoseSetting.DEFAULT).copy(value = "120", value2 = "130", showIssues = true)
        snap("reading_edit_issues") { ReadingEditScreen(ReadingEditUiState.Editing(form, ReadingForms.issues(form, clock)), ReadingKind.BLOOD_PRESSURE, false, {}, {}) }
    }

    @Test
    fun manualEntryGlucose() {
        val form = ReadingForms.blank(ReadingKind.GLUCOSE, clock, mmol).copy(value = "5.6")
        snap("reading_edit_glucose", dark = true) { ReadingEditScreen(ReadingEditUiState.Editing(form, emptySet()), ReadingKind.GLUCOSE, false, {}, {}) }
    }
}
