package com.pirlruc.medsilo.ui.trends

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.captureRoboImage
import com.pirlruc.medsilo.ui.records.Load
import com.pirlruc.medsilo.ui.theme.MedsiloTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * CUI-TEST-001 goldens for the trend screens: one point, comparators, per-report ranges, a continuous band, results
 * that cannot be drawn, empty, closed, dark and large font. Synthetic values only.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], application = Application::class, qualifiers = "w360dp-h740dp-xhdpi")
class TrendsScreenshotTest {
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

    private fun detail(state: TrendDetailUiState) = @Composable { TrendDetailScreen(state, {}, {}) }

    private fun list(state: TrendsUiState) = @Composable { TrendsScreen(state, {}, {}, {}) }

    @Test
    fun listContent() = snap("trends_list", content = list(TrendsUiState.Open(Load.Ready(TrendSamples.list))))

    @Test
    fun listEmpty() = snap("trends_list_empty", content = list(TrendsUiState.Open(Load.Ready(emptyList()))))

    @Test
    fun listClosed() = snap("trends_list_closed", content = list(TrendsUiState.Closed))

    @Test
    fun onePoint() = snap("trend_one_point", content = detail(TrendDetailUiState.Ready(TrendSamples.single)))

    @Test
    fun continuousBand() = snap("trend_continuous_band", content = detail(TrendDetailUiState.Ready(TrendSamples.sameRange, "p3")))

    @Test
    fun differingRanges() = snap("trend_differing_ranges", content = detail(TrendDetailUiState.Ready(TrendSamples.differingRanges)))

    @Test
    fun comparators() = snap("trend_comparators", content = detail(TrendDetailUiState.Ready(TrendSamples.comparators)))

    @Test
    fun unplotted() = snap("trend_unplotted", content = detail(TrendDetailUiState.Ready(TrendSamples.onlyUnplotted)))

    @Test
    fun missing() = snap("trend_missing", content = detail(TrendDetailUiState.Missing))

    @Test
    fun dark() = snap("trend_dark", dark = true, content = detail(TrendDetailUiState.Ready(TrendSamples.comparators)))

    @Test
    fun largeFont() = snap("trend_large_font", fontScale = 1.5f, content = detail(TrendDetailUiState.Ready(TrendSamples.differingRanges)))
}
