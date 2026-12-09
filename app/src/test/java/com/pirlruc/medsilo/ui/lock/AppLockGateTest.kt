package com.pirlruc.medsilo.ui.lock

import android.app.Application
import android.os.Looper
import androidx.activity.compose.setContent
import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.domain.lock.Keyring
import com.pirlruc.medsilo.domain.lock.LockoutSample
import com.pirlruc.medsilo.ui.theme.MedsiloTheme
import java.time.Duration
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class AppLockGateTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val store = MemorySlots()
    private val source = SoftwareCipherSource()
    private val keyring = Keyring(store, { LockoutSample(1L, 1L, 1) })
    private val recovery = "ABCD-1234-EFGH-5678"
    private var closed = 0

    private fun text(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    private fun model(graceMs: Long = LockViewModel.SESSION_GRACE_MS) = LockViewModel(
        keyring = keyring,
        computation = Dispatchers.Unconfined,
        closeSession = { closed += 1 },
        sessionGraceMs = graceMs,
        biometrics = BiometricMasterWrap(source),
    )

    private fun show(model: LockViewModel) {
        val activity = Robolectric.buildActivity(FragmentActivity::class.java).setup().get()
        activity.setContent {
            MedsiloTheme { AppLockGate(model) { Text("records-content") } }
        }
        compose.waitForIdle()
    }

    private fun contentShown(): Boolean = compose.onAllNodesWithTextCount("records-content") > 0

    private fun androidx.compose.ui.test.junit4.ComposeTestRule.onAllNodesWithTextCount(label: String): Int = onAllNodes(androidx.compose.ui.test.hasText(label)).fetchSemanticsNodes().size

    private fun provision() {
        assertTrue(keyring.provision("2468", recovery))
        keyring.close()
    }

    @Test
    fun setupThenContent() {
        val model = model()
        show(model)
        compose.onNodeWithText(text(R.string.setup_title)).assertExists()
        compose.onNodeWithText(text(R.string.setup_pin_label)).performTextInput("2468")
        compose.onNodeWithText(text(R.string.setup_pin_confirm)).performTextInput("2468")
        compose.onNodeWithText(text(R.string.setup_saved_check)).performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.setup_continue)).performScrollTo().performClick()
        compose.waitForIdle()
        assertTrue(contentShown())
    }

    @Test
    fun lockedShowsUnlockAndCorrectPinOpensContent() {
        provision()
        show(model())
        assertEquals(false, contentShown())
        compose.onNodeWithText(text(R.string.lock_pin)).performTextInput("2468")
        compose.onNodeWithText(text(R.string.unlock_action)).performClick()
        compose.waitForIdle()
        assertTrue(contentShown())
    }

    @Test
    fun forgotPinOpensRecoverAndBackReturns() {
        provision()
        show(model())
        compose.onNodeWithText(text(R.string.unlock_forgot)).performClick()
        compose.onNodeWithText(text(R.string.recover_title)).assertExists()
        compose.onNodeWithText(text(R.string.settings_back)).performClick()
        compose.onNodeWithText(text(R.string.unlock_title)).assertExists()
    }

    @Test
    fun biometricPromptFailureLeavesThePinAvailable() {
        provision()
        keyring.unlockWithPin("2468")
        val first = model()
        first.requestToggleBiometric()
        first.setPin("2468")
        first.confirmSensitiveAction()
        first.onBiometricSuccess(checkNotNull(first.prepareBiometric()))
        keyring.close()
        val cold = model()
        show(cold)
        cold.setBiometricAvailable(true)
        shadowOf(Looper.getMainLooper()).idle()
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.unlock_bio)).assertExists()
        compose.onNodeWithText(text(R.string.bio_use_pin)).performClick()
        compose.onNodeWithText(text(R.string.lock_pin)).assertExists()
    }

    @Test
    fun pickerCoverAndEvictionHideTheContent() {
        provision()
        val model = model(graceMs = 10L)
        show(model)
        compose.onNodeWithText(text(R.string.lock_pin)).performTextInput("2468")
        compose.onNodeWithText(text(R.string.unlock_action)).performClick()
        compose.waitForIdle()
        assertTrue(contentShown())
        model.setExternalUiActive(true)
        compose.waitForIdle()
        assertTrue(contentShown())
        model.setExternalUiActive(false)
        model.onAppBackgrounded()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
        compose.waitForIdle()
        assertEquals(1, closed)
        assertEquals(false, contentShown())
    }

    @Test
    fun processLifecycleEventsReachTheViewModel() {
        provision()
        val model = model(graceMs = 10L)
        show(model)
        compose.onNodeWithText(text(R.string.lock_pin)).performTextInput("2468")
        compose.onNodeWithText(text(R.string.unlock_action)).performClick()
        compose.waitForIdle()
        val registry = ProcessLifecycleOwner.get().lifecycle as LifecycleRegistry
        registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.unlock_title)).assertExists()
    }
}
