package com.pirlruc.medsilo.ui.lock

import androidx.biometric.BiometricPrompt
import androidx.biometric.resultWithoutCrypto
import org.junit.Assert.assertEquals
import org.junit.Test

class BiometricCallbackTest {
    private val events = mutableListOf<String>()
    private val callback = biometricCallback(
        PromptSink(onSuccess = { events += "ok:${it == null}" }, onError = { events += "err:$it" }, onClosed = { events += "closed" }),
    )

    @Test
    fun successClosesThePromptAndPassesTheCipherOrNull() {
        callback.onAuthenticationSucceeded(resultWithoutCrypto())
        assertEquals(listOf("closed", "ok:true"), events)
    }

    @Test
    fun negativeButtonAndUserCancelMeanUseThePin() {
        callback.onAuthenticationError(BiometricPrompt.ERROR_NEGATIVE_BUTTON, "no")
        callback.onAuthenticationError(BiometricPrompt.ERROR_USER_CANCELED, "no")
        assertEquals(listOf("closed", "err:$BIOMETRIC_PIN_FALLBACK", "closed", "err:$BIOMETRIC_PIN_FALLBACK"), events)
    }

    @Test
    fun otherErrorsPassTheirMessage() {
        callback.onAuthenticationError(BiometricPrompt.ERROR_LOCKOUT, "Too many tries")
        assertEquals(listOf("closed", "err:Too many tries"), events)
    }
}
