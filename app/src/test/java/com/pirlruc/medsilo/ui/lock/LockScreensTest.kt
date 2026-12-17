package com.pirlruc.medsilo.ui.lock

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.ui.theme.MedsiloTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class LockScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<String>()

    private fun text(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    private fun click(id: Int) {
        compose.onNodeWithText(text(id)).performScrollTo().performClick()
    }

    private fun clickText(label: String) {
        compose.onNodeWithText(label).performScrollTo().performClick()
    }

    @Test
    fun unlockFormShowsPinAndForwardsActions() {
        var state by mutableStateOf(LockUiState(setupComplete = true, pin = "1234"))
        compose.setContent {
            MedsiloTheme(darkTheme = true) {
                UnlockScreen(
                    state = state,
                    onPin = { calls += "pin:$it" },
                    onUnlock = { calls += "unlock" },
                    onBiometric = { calls += "bio" },
                    onForgot = { calls += "forgot" },
                    onPinFallback = { calls += "fallback" },
                )
            }
        }
        compose.onNodeWithText("PIN").performTextInput("5")
        click(R.string.unlock_action)
        click(R.string.unlock_forgot)
        assertEquals(listOf("pin:51234", "unlock", "forgot"), calls)
        state = state.copy(pin = "12", error = "Incorrect PIN.", working = true)
        compose.waitForIdle()
        compose.onNodeWithText("Incorrect PIN.").assertExists()
        state = LockUiState(biometric = true, biometricAvailable = true)
        compose.waitForIdle()
        click(R.string.unlock_bio)
        click(R.string.bio_use_pin)
        assertTrue(calls.containsAll(listOf("bio", "fallback")))
        state = LockUiState(biometric = true, biometricAvailable = true, pinFallback = true, pin = "1234")
        compose.waitForIdle()
        compose.onNodeWithText("PIN").assertExists()
    }

    @Test
    fun sealPaneOffersBiometricOrSkip() {
        compose.setContent {
            MedsiloTheme {
                UnlockScreen(
                    state = LockUiState(pendingBiometricSeal = true, biometricAvailable = true, error = "no"),
                    onPin = {},
                    onUnlock = {},
                    onBiometric = { calls += "bio" },
                    onForgot = {},
                    onPinFallback = { calls += "skip" },
                )
            }
        }
        click(R.string.unlock_bio)
        click(R.string.bio_skip)
        assertEquals(listOf("bio", "skip"), calls)
    }

    @Test
    fun recoverScreenSubmitsAndGoesBack() {
        compose.setContent {
            MedsiloTheme {
                RecoverPinScreen(
                    state = LockUiState(pin = "AB", pinConfirm = "1234", working = false),
                    onRecovery = { calls += "code:$it" },
                    onNewPin = { calls += "pin:$it" },
                    onSubmit = { calls += "submit" },
                    onBack = { calls += "back" },
                )
            }
        }
        compose.onNodeWithText(text(R.string.recover_code)).performTextInput("C")
        compose.onNodeWithText("New PIN (4–8 digits)").performTextInput("5")
        click(R.string.recover_reset)
        click(R.string.settings_back)
        assertTrue(calls.containsAll(listOf("code:CAB", "pin:51234", "submit", "back")))
    }

    @Test
    fun setupScreenCollectsPinsAcknowledgementAndBiometric() {
        var state by mutableStateOf(LockUiState(recoveryCode = "AAAA-BBBB", biometricAvailable = true))
        compose.setContent {
            MedsiloTheme {
                LockSetupScreen(
                    state = state,
                    onPin = { calls += "pin:$it" },
                    onConfirm = { calls += "confirm:$it" },
                    onSaved = { calls += "saved:$it" },
                    onBiometric = { calls += "bio:$it" },
                    onContinue = { calls += "continue" },
                )
            }
        }
        compose.onNodeWithText("PIN (4–8 digits)").performScrollTo().performTextInput("1")
        compose.onNodeWithText("Confirm PIN").performScrollTo().performTextInput("2")
        clickText("I saved the recovery code")
        clickText("Unlock with biometrics")
        click(R.string.setup_continue)
        assertTrue(calls.containsAll(listOf("pin:1", "confirm:2", "saved:true", "bio:true", "continue")))
        compose.onNodeWithContentDescription(text(R.string.clip_label)).performScrollTo().performClick()
        state = state.copy(recoveryConfirm = true, biometric = true, working = true, error = "short")
        compose.waitForIdle()
        compose.onNodeWithText("short").assertExists()
        state = LockUiState(biometricAvailable = false)
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithText("Unlock with biometrics").fetchSemanticsNodes().isEmpty())
    }

    private fun actions() = SecurityActions(
        onToggleBiometric = { calls += "toggle" },
        onRotateRecovery = { calls += "rotate" },
        onRetryRotate = { calls += "retry" },
        onChangePin = { calls += "change" },
        onDismissRecovery = { calls += "dismiss" },
        onConfirm = { calls += "confirm" },
        onCancel = { calls += "cancel" },
        onPin = { calls += "pin:$it" },
        onNewPin = { calls += "new:$it" },
    )

    @Test
    fun securityCardTogglesBiometricRotatesAndChanges() {
        var state by mutableStateOf(LockUiState(biometricAvailable = true, status = "ok", error = "bad"))
        compose.setContent {
            MedsiloTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) { SecuritySettingsCard(state, actions()) }
            }
        }
        click(R.string.bio_enable)
        click(R.string.lock_change_pin)
        click(R.string.lock_rotate)
        state = state.copy(biometric = true, newRecoveryCode = "EEEE-FFFF")
        compose.waitForIdle()
        click(R.string.bio_disable)
        click(R.string.lock_saved)
        assertEquals(listOf("toggle", "change", "rotate", "toggle", "dismiss"), calls)
        compose.onNodeWithText("ok").assertExists()
        compose.onNodeWithText("bad").assertExists()
    }

    @Test
    fun anUncertainRotationShowsTheCodeTheNoteAndARetryButton() {
        val state = LockUiState(newRecoveryCode = "EEEE-FFFF", rotationUncertain = true, status = text(R.string.lock_rotate_uncertain))
        compose.setContent {
            MedsiloTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) { SecuritySettingsCard(state, actions()) }
            }
        }
        compose.onNodeWithText(text(R.string.lock_rotate_uncertain)).assertExists()
        click(R.string.lock_rotate_retry)
        assertEquals(listOf("retry"), calls)
    }

    @Test
    fun securityCardAsksForThePinBeforeEachSensitiveAction() {
        var state by mutableStateOf(LockUiState(pendingSensitiveAction = SensitiveLockAction.ROTATE_RECOVERY))
        compose.setContent {
            MedsiloTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) { SecuritySettingsCard(state, actions()) }
            }
        }
        compose.onNodeWithText(text(R.string.lock_confirm_rotate)).assertExists()
        compose.onNodeWithText(text(R.string.lock_pin)).performTextInput("9")
        click(R.string.lock_confirm)
        click(R.string.action_cancel)
        state = LockUiState(pendingSensitiveAction = SensitiveLockAction.TOGGLE_BIOMETRIC)
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.lock_confirm_biometric)).assertExists()
        state = LockUiState(pendingSensitiveAction = SensitiveLockAction.CHANGE_PIN, pin = "2468")
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.lock_confirm_change_pin)).assertExists()
        compose.onNodeWithText(text(R.string.lock_new_pin_label)).performTextInput("1")
        assertEquals(listOf("pin:9", "confirm", "cancel", "new:1"), calls)
    }

    @Test
    fun workingDisablesTheSecurityButtons() {
        compose.setContent {
            MedsiloTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) { SecuritySettingsCard(LockUiState(working = true), actions()) }
            }
        }
        compose.onNodeWithText(text(R.string.lock_rotate)).assertIsNotEnabled()
    }

    @Test
    fun chromeHelpersRenderBothBranches() {
        var working by mutableStateOf(true)
        var message by mutableStateOf<String?>("oops")
        var checked by mutableStateOf(false)
        compose.setContent {
            MedsiloTheme {
                LockScreenColumn {
                    MedSiloBrand()
                    LockWorkingIndicator(working)
                    LockError(message)
                    CheckRow(checked, true, "agree") { checked = it }
                    PinSecretField("1", {}, "secret", enabled = false)
                    PickerPrivacyCover()
                }
            }
        }
        clickText("agree")
        assertTrue(checked)
        working = false
        message = null
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithText("oops").fetchSemanticsNodes().isEmpty())
    }
}
