package com.pirlruc.medsilo.ui.lock

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.captureRoboImage
import com.pirlruc.medsilo.domain.person.InstallState
import com.pirlruc.medsilo.ui.theme.MedsiloTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** CUI-TEST-001 goldens for the two fixed explanations: light, dark, Portuguese and 200% font size. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], application = Application::class, qualifiers = "w360dp-h740dp-xhdpi")
class BlockedScreenshotTest {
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

    @Test
    fun oldInstall() = snap("blocked_old_install") { BlockedOverlay(InstallState.OLD_INSTALL) }

    @Test
    fun oldInstallDark() = snap("blocked_old_install_dark", dark = true) { BlockedOverlay(InstallState.OLD_INSTALL) }

    @Test
    @Config(qualifiers = "pt-rPT-w360dp-h740dp-xhdpi")
    fun oldInstallPt() = snap("blocked_old_install_pt") { BlockedOverlay(InstallState.OLD_INSTALL) }

    @Test
    fun oldInstallLargeFont() = snap("blocked_old_install_large_font", fontScale = 2f) { BlockedOverlay(InstallState.OLD_INSTALL) }

    @Test
    fun keysLost() = snap("blocked_keys_lost") { BlockedOverlay(InstallState.KEYS_LOST) }

    @Test
    fun keysLostDark() = snap("blocked_keys_lost_dark", dark = true) { BlockedOverlay(InstallState.KEYS_LOST) }

    @Test
    @Config(qualifiers = "pt-rPT-w360dp-h740dp-xhdpi")
    fun keysLostPt() = snap("blocked_keys_lost_pt") { BlockedOverlay(InstallState.KEYS_LOST) }

    @Test
    fun keysLostLargeFont() = snap("blocked_keys_lost_large_font", fontScale = 2f) { BlockedOverlay(InstallState.KEYS_LOST) }
}
