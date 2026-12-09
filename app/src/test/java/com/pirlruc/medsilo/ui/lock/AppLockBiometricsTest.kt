package com.pirlruc.medsilo.ui.lock

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLockBiometricsTest {
    private val ready = LockUiState(setupComplete = true, biometric = true, biometricAvailable = true)

    @Test
    fun autoPromptsOnlyWhenLockedWithBiometricsOn() {
        assertTrue(shouldAutoPrompt(ready))
        assertFalse(shouldAutoPrompt(ready.copy(biometric = false)))
        assertFalse(shouldAutoPrompt(ready.copy(biometricAvailable = false)))
        assertFalse(shouldAutoPrompt(ready.copy(working = true)))
        assertFalse(shouldAutoPrompt(ready.copy(unlocked = true)))
        assertFalse(shouldAutoPrompt(ready.copy(recovering = true)))
        assertFalse(shouldAutoPrompt(ready.copy(pinFallback = true)))
        assertFalse(shouldAutoPrompt(ready.copy(setupComplete = false)))
    }

    @Test
    fun sealingPromptsEvenWhenUnlocked() {
        assertTrue(shouldAutoPrompt(ready.copy(unlocked = true, pendingBiometricSeal = true)))
    }
}
