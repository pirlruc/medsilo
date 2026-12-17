package com.pirlruc.medsilo.ui.appointments

import android.app.Application
import android.view.WindowManager
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.pirlruc.medsilo.domain.appointment.CalendarSection
import com.pirlruc.medsilo.domain.appointment.CalendarSection.Kind
import com.pirlruc.medsilo.domain.appointment.EventLabels
import com.pirlruc.medsilo.domain.appointment.PermissionAsk
import com.pirlruc.medsilo.ui.theme.MedsiloTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/**
 * ANDROID-SEC-003: every dialog the calendar screens add keeps FLAG_SECURE on its own window. The test activity has no
 * FLAG_SECURE, so a dialog that only inherited it would fail here. Synthetic data only.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "w411dp-h2400dp")
class CalendarDialogsSecureTest {
    @get:Rule
    val compose = createComposeRule()

    private val labels = EventLabels("Appointment", "With:")
    private val setting = CalendarSettingView(true, 7, "Synthetic", "synthetic@example.invalid", false, "fp-synthetic")

    /** Shows [content], checks the dialog tagged [tag] is on screen, and returns whether its window has FLAG_SECURE. */
    private fun secure(tag: String, content: @Composable () -> Unit): Boolean {
        compose.setContent { MedsiloTheme { content() } }
        compose.waitForIdle()
        compose.onNodeWithTag(tag).assertExists()
        val shown = ShadowDialog.getShownDialogs()
        assertEquals(1, shown.size)
        val dialog = shown.single()
        assertTrue(dialog.isShowing)
        return dialog.window!!.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0
    }

    private fun detail(panel: CalendarPanel, confirm: DetailConfirm? = null) = @Composable {
        val view = AppointmentView(AppointmentSamples.upcoming, null, false, false)
        AppointmentDetailScreen(AppointmentDetailUiState.Shown(view, confirm, calendar = panel), {}, AppointmentDetailNavigation({}, {}, {}, {}))
    }

    private fun warning(work: CalendarWork, second: Boolean = false) = CalendarWarnings.of(work, AppointmentSamples.upcoming, labels, setting, second)

    private fun settings(dialog: SettingsDialog, sdk: Int) = @Composable {
        CalendarSettingsScreen(CalendarSettingsUiState.Shown(setting, PermissionAsk.ON, sdk, dialog = dialog), {}, {})
    }

    @Test
    fun theTestWindowHasNoSecureFlagOfItsOwn() {
        assertFalse(secure(PROBE) { AlertDialog(onDismissRequest = {}, confirmButton = {}, modifier = Modifier.testTag(PROBE)) })
    }

    @Test
    fun theDirectWarningIsSecure() {
        val panel = CalendarPanel(CalendarSection(Kind.NOT_ADDED), true, setting, warning(CalendarWork.ADD))
        assertTrue(secure(AppointmentTags.CAL_WARNING, detail(panel)))
    }

    @Test
    fun theHandOffWarningWithASecondEventIsSecure() {
        val panel = CalendarPanel(CalendarSection(Kind.OPENED_IN_CALENDAR_APP, openedAtMs = 1), false, setting, warning(CalendarWork.HAND_OFF, true))
        assertTrue(secure(AppointmentTags.CAL_WARNING, detail(panel)))
    }

    @Test
    fun theEditTextCheckWarningIsSecure() {
        val state = AppointmentEditUiState.CalendarCheck(AppointmentSamples.UPCOMING_ID, warning(CalendarWork.UPDATE))
        assertTrue(secure(AppointmentTags.CAL_WARNING) { AppointmentEditScreen(state, false, {}, {}) })
    }

    @Test
    fun deleteAnywayIsSecure() {
        val panel = CalendarPanel(CalendarSection(Kind.LINKED), true)
        assertTrue(secure(AppointmentTags.CONFIRM, detail(panel, DetailConfirm.DELETE_ANYWAY)))
    }

    @Test
    fun theCancelDialogWithTheRemoveChoiceIsSecure() {
        val panel = CalendarPanel(CalendarSection(Kind.LINKED), true)
        assertTrue(secure(AppointmentTags.CONFIRM, detail(panel, DetailConfirm.CANCEL)))
    }

    @Test
    fun theCancelDialogOfAHandedOffEventIsSecure() {
        val panel = CalendarPanel(CalendarSection(Kind.OPENED_IN_CALENDAR_APP, openedAtMs = 1))
        assertTrue(secure(AppointmentTags.CONFIRM, detail(panel, DetailConfirm.CANCEL)))
    }

    @Test
    fun removeAllIsSecure() {
        assertTrue(secure(AppointmentTags.CONFIRM, settings(SettingsDialog.REMOVE_ALL, 36)))
    }

    @Test
    fun turningOffWithRevokeIsSecure() {
        assertTrue(secure(AppointmentTags.CONFIRM, settings(SettingsDialog.TURNED_OFF, 36)))
    }

    @Test
    fun turningOffWithOpenSettingsIsSecure() {
        assertTrue(secure(AppointmentTags.CONFIRM, settings(SettingsDialog.TURNED_OFF, 28)))
    }

    private companion object {
        /** A bare dialog without SecureOn: the control that shows this check can fail. */
        const val PROBE = "secure_probe"
    }
}
