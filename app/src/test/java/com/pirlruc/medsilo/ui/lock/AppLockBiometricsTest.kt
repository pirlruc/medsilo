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
        assertFalse(shouldAutoPrompt(ready.copy(blocked = com.pirlruc.medsilo.domain.person.InstallState.OLD_INSTALL)))
        assertFalse(shouldAutoPrompt(ready.copy(blocked = com.pirlruc.medsilo.domain.person.InstallState.KEYS_LOST, pendingBiometricSeal = true)))
    }

    @Test
    fun sealingPromptsEvenWhenUnlocked() {
        assertTrue(shouldAutoPrompt(ready.copy(unlocked = true, pendingBiometricSeal = true)))
    }
}
