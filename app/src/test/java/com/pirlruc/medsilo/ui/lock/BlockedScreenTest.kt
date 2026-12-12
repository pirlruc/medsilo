package com.pirlruc.medsilo.ui.lock

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.domain.lock.Keyring
import com.pirlruc.medsilo.domain.lock.LockoutSample
import com.pirlruc.medsilo.domain.person.InstallState
import com.pirlruc.medsilo.ui.theme.MedsiloTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The two fixed explanations, as the lock layer shows them: full text, a heading, and nothing to press. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class BlockedScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val oldInstall = listOf(
        R.string.blocked_old_install_title,
        R.string.blocked_old_install_cause,
        R.string.blocked_old_install_kept,
        R.string.blocked_old_install_uninstall,
    )

    private val keysLost = listOf(
        R.string.blocked_keys_lost_title,
        R.string.blocked_keys_lost_cause,
        R.string.blocked_keys_lost_kept,
        R.string.blocked_keys_lost_restart,
        R.string.blocked_keys_lost_uninstall,
    )

    private fun text(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    private fun show(reason: InstallState, setupComplete: Boolean, fontScale: Float = 1f) {
        val model = LockViewModel(Keyring(MemorySlots(), { LockoutSample(0L, 0L, 0) }), installState = { reason })
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                MedsiloTheme { LockChromeLayer(LockUiState(setupComplete = setupComplete, blocked = reason), model) {} }
            }
        }
    }

    private fun assertShows(shown: List<Int>, other: List<Int>) {
        compose.onNodeWithTag("blocked_screen").assertExists()
        shown.forEach { compose.onNodeWithText(text(it)).performScrollTo().assertIsDisplayed() }
        other.forEach { compose.onAllNodesWithText(text(it)).assertCountEquals(0) }
        compose.onNode(isHeading()).assertExists()
        compose.onNodeWithText(text(shown.first())).assert(isHeading())
    }

    /** No click, long press, text entry or role of any kind, also on nodes merged into a parent. Scrolling is allowed. */
    private fun assertNoAction() {
        val actions = listOf(SemanticsActions.OnClick, SemanticsActions.OnLongClick, SemanticsActions.SetText, SemanticsActions.CustomActions)
        actions.forEach { compose.onAllNodes(SemanticsMatcher.keyIsDefined(it), useUnmergedTree = true).assertCountEquals(0) }
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Role), useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun anOlderInstallIsExplainedInsteadOfUnlock() {
        show(InstallState.OLD_INSTALL, setupComplete = true)
        assertShows(oldInstall, keysLost)
        assertNoAction()
    }

    @Test
    fun lostKeysAreExplainedInsteadOfSetup() {
        show(InstallState.KEYS_LOST, setupComplete = false)
        assertShows(keysLost, oldInstall)
        assertNoAction()
    }

    @Test
    fun theWholeTextIsReachableAtDoubleFontSize() {
        show(InstallState.KEYS_LOST, setupComplete = false, fontScale = 2f)
        assertShows(keysLost, oldInstall)
        assertNoAction()
    }
}
