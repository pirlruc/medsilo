package com.pirlruc.medsilo.ui.medication

import android.app.Application
import android.view.WindowManager
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.pirlruc.medsilo.ui.records.Load
import com.pirlruc.medsilo.ui.records.RecordsTags
import com.pirlruc.medsilo.ui.theme.MedsiloTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/**
 * ANDROID-SEC-003: the confirmation of removing an as-needed dose keeps FLAG_SECURE on its own window. The test activity
 * has no FLAG_SECURE, so a dialog that only inherited it would fail here. Synthetic data only.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "w411dp-h2400dp")
class MedicationDialogsSecureTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theRemoveConfirmationIsSecure() {
        val view = HistoryView(MedSamples.prn, listOf(MedSamples.prnEntry(0xe1, MedSamples.TODAY, 600)))
        val state = DoseHistoryUiState.Open(Load.Ready(view), confirmRemove = MedSamples.uuid(0xe1))
        compose.setContent { MedsiloTheme { DoseHistoryScreen(state, {}, {}) } }
        compose.waitForIdle()
        compose.onNodeWithTag(RecordsTags.CONFIRM).assertExists()
        val shown = ShadowDialog.getShownDialogs()
        assertEquals(1, shown.size)
        assertTrue(shown.single().window!!.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
    }
}
