package com.pirlruc.medsilo.ui.reminders

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.captureRoboImage
import com.pirlruc.medsilo.ui.medication.MedSamples
import com.pirlruc.medsilo.ui.medication.TodayScreen
import com.pirlruc.medsilo.ui.medication.TodayUiState
import com.pirlruc.medsilo.ui.records.Load
import com.pirlruc.medsilo.ui.theme.MedsiloTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * CUI-TEST-001 goldens for the reminder settings: everything on, notifications askable with exact timing off, refused
 * for good, below API 31 (no exact row), Portuguese, dark, large font, and Today's neutral row.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], application = Application::class, qualifiers = "w360dp-h740dp-xhdpi")
class ReminderSettingsScreenshotTest {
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

    private fun screen(notifications: NotificationAccess, exact: ExactAccess) =
        @Composable { ReminderSettingsScreen(ReminderAccess(notifications, exact), {}, {}) }

    @Test
    fun allOn() = snap("reminder_settings_on", content = screen(NotificationAccess.ON, ExactAccess.ON))

    @Test
    fun askAndExactOff() = snap("reminder_settings_ask_exact_off", content = screen(NotificationAccess.ASK, ExactAccess.OFF))

    @Test
    fun blocked() = snap("reminder_settings_blocked", content = screen(NotificationAccess.BLOCKED, ExactAccess.ON))

    @Test
    fun belowApi31() = snap("reminder_settings_api30", content = screen(NotificationAccess.BLOCKED, ExactAccess.NOT_NEEDED))

    @Test
    @Config(qualifiers = "pt-rPT-w360dp-h740dp-xhdpi")
    fun portuguese() = snap("reminder_settings_pt", content = screen(NotificationAccess.ASK, ExactAccess.OFF))

    @Test
    fun dark() = snap("reminder_settings_dark", dark = true, content = screen(NotificationAccess.ASK, ExactAccess.OFF))

    @Test
    fun largeFont() = snap("reminder_settings_large_font", fontScale = 1.5f, content = screen(NotificationAccess.BLOCKED, ExactAccess.OFF))

    @Test
    fun todayRow() = snap("medication_today_reminder_note") {
        TodayScreen(TodayUiState.Open(MedSamples.TODAY, Load.Ready(emptyList())), {}, {}, reminderNote = true) {}
    }
}
