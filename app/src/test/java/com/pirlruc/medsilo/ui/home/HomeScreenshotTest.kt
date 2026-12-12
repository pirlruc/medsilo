package com.pirlruc.medsilo.ui.home

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.captureRoboImage
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.domain.person.PersonRecord
import com.pirlruc.medsilo.domain.person.PersonRegistry
import com.pirlruc.medsilo.ui.theme.MedsiloTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** CUI-TEST-001 goldens for the notices on home: unreadable names, and another person opened by unlock. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], application = Application::class, qualifiers = "w360dp-h740dp-xhdpi")
class HomeScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private fun snap(name: String, dark: Boolean = false, fontScale: Float = 1f, content: @Composable () -> Unit) {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                MedsiloTheme(darkTheme = dark) { content() }
            }
        }
        compose.onRoot().captureRoboImage("$name.png")
    }

    private fun people(vararg labels: String) = listOf(PersonRegistry.owner()) + labels.mapIndexed { index, label -> PersonRecord("000000000000000$index", "x", label) }

    @Composable
    private fun Unreadable() {
        val labels = (1..2).map { stringResource(R.string.home_person_numbered, it) }
        val state = HomeUiState(people(*labels.toTypedArray()), PersonRegistry.DEFAULT_ID, peopleUnreadable = true)
        HomeScreen(state, {}, {}, {})
    }

    @Composable
    private fun OpenedInstead() {
        HomeScreen(HomeUiState(people("Maria", "João Silva"), PersonRegistry.DEFAULT_ID), {}, {}, {}, openedInstead = true)
    }

    @Test
    fun namesUnreadable() = snap("home_names_unreadable") { Unreadable() }

    @Test
    fun namesUnreadableDark() = snap("home_names_unreadable_dark", dark = true) { Unreadable() }

    @Test
    @Config(qualifiers = "pt-rPT-w360dp-h740dp-xhdpi")
    fun namesUnreadablePt() = snap("home_names_unreadable_pt") { Unreadable() }

    @Test
    fun namesUnreadableLargeFont() = snap("home_names_unreadable_large_font", fontScale = 2f) { Unreadable() }

    @Test
    fun openedInstead() = snap("home_opened_instead") { OpenedInstead() }

    @Test
    @Config(qualifiers = "pt-rPT-w360dp-h740dp-xhdpi")
    fun openedInsteadPt() = snap("home_opened_instead_pt") { OpenedInstead() }
}
