package com.pirlruc.medsilo.ui.lock

import android.security.keystore.KeyPermanentlyInvalidatedException
import com.pirlruc.medsilo.domain.lock.Keyring
import com.pirlruc.medsilo.domain.lock.LockoutSample
import com.pirlruc.medsilo.domain.lock.SlotStore
import com.pirlruc.medsilo.domain.person.InstallState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

internal class MemorySlots : SlotStore {
    val slots = LinkedHashMap<String, ByteArray>()
    var failWrites = false
    var failOn: String? = null
    var crash: RuntimeException? = null

    override fun read(slot: String): ByteArray? = slots[slot]?.copyOf()

    override fun present(slot: String): Boolean = slots.containsKey(slot)

    override fun commit(changes: Map<String, ByteArray?>): Boolean {
        crash?.let { throw it }
        if (failWrites || failOn in changes.keys) return false
        changes.forEach { (slot, value) -> if (value == null) slots.remove(slot) else slots[slot] = value.copyOf() }
        return true
    }

    override fun names(): Set<String> = slots.keys.toSet()
}

@OptIn(ExperimentalCoroutinesApi::class)
class LockViewModelTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val store = MemorySlots()
    private val source = SoftwareCipherSource()
    private var sample = LockoutSample(1_000_000L, 1_000L, 1)
    private var opened = 0
    private var closed = 0
    private val recovery = "ABCD-1234-EFGH-5678"

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun keyring() = Keyring(store, { sample })

    private fun model(
        keyring: Keyring = keyring(),
        withBiometrics: Boolean = true,
        graceMs: Long = 1_000L,
        state: InstallState = InstallState.READY,
    ) = LockViewModel(
        keyring = keyring,
        computation = dispatcher,
        openDatabase = { opened += 1 },
        closeSession = { closed += 1 },
        sessionGraceMs = graceMs,
        biometrics = if (withBiometrics) BiometricMasterWrap(source) else null,
        installState = { state },
    )

    private fun provisioned(): LockViewModel {
        assertTrue(keyring().also { it.provision("2468", recovery) }.isProvisioned())
        return model()
    }

    private fun unlocked(): LockViewModel = provisioned().also {
        it.setPin("2468")
        it.unlockWithPin()
        assertTrue(it.state.value.unlocked)
    }

    private fun setUpFresh(pin: String = "2468", confirm: String = pin, saved: Boolean = true, biometric: Boolean = false): LockViewModel {
        val model = model()
        model.setPin(pin)
        model.setPinConfirm(confirm)
        model.setRecoveryConfirm(saved)
        model.setBiometric(biometric)
        return model
    }

    @Test
    fun freshInstallOffersARecoveryCodeAndValidatesSetup() {
        val model = setUpFresh(pin = "12")
        assertFalse(model.state.value.setupComplete)
        assertTrue(model.state.value.recoveryCode.isNotBlank())
        model.completeSetup()
        assertEquals("PIN must be 4–8 digits.", model.state.value.error)
        model.setPin("2468")
        model.completeSetup()
        assertEquals("PIN confirmation does not match.", model.state.value.error)
        model.setPinConfirm("2468")
        model.setRecoveryConfirm(false)
        model.completeSetup()
        assertEquals("Confirm that you saved the recovery code.", model.state.value.error)
        assertEquals(0, opened)
    }

    @Test
    fun pinFilteringKeepsDigitsOnly() {
        val model = model()
        model.setPin("1a2b3c4d5e6f7g8h9")
        assertEquals("12345678", model.state.value.pin)
        model.setPinConfirm("x9y")
        assertEquals("9", model.state.value.pinConfirm)
        model.setRecoveryTyped("ab-cd")
        assertEquals("ab-cd", model.state.value.pin)
    }

    @Test
    fun setupProvisionsOpensTheDatabaseAndAsksToSealBiometrics() {
        val model = setUpFresh(biometric = true)
        model.completeSetup()
        val state = model.state.value
        assertTrue(state.setupComplete && state.unlocked)
        assertTrue(state.pendingBiometricSeal)
        assertEquals(1, opened)
        assertEquals("", state.pin)
        assertTrue(store.slots.keys.containsAll(listOf("lock.pin", "lock.recovery", "vault.default")))
    }

    @Test
    fun setupFailureStaysOnTheSetupScreen() {
        store.failWrites = true
        val model = setUpFresh()
        model.completeSetup()
        assertEquals("Could not store the lock.", model.state.value.error)
        assertFalse(model.state.value.setupComplete)
        assertEquals(0, opened)
    }

    @Test
    fun correctPinUnlocksAndOpensTheDatabase() {
        val model = unlocked()
        assertEquals(1, opened)
        assertNull(model.state.value.error)
        assertEquals("", model.state.value.pin)
    }

    @Test
    fun emptyTapIsNotAnAttemptAndWrongPinsLockOut() {
        val model = provisioned()
        model.unlockWithPin()
        assertEquals("Enter a 4–8 digit PIN.", model.state.value.error)
        assertFalse(store.slots.containsKey("lock.lockout"))
        model.setPin("0000")
        model.unlockWithPin()
        assertEquals("Incorrect PIN.", model.state.value.error)
        repeat(4) { model.unlockWithPin() }
        assertTrue(model.state.value.error!!.startsWith("Too many attempts"))
        model.setPin("2468")
        model.unlockWithPin()
        assertTrue(model.state.value.error!!.startsWith("Too many attempts"))
        assertFalse(model.state.value.unlocked)
        assertEquals(0, opened)
    }

    @Test
    fun unsupportedPinSlotReportsAnUnlockFailure() {
        val model = provisioned()
        store.slots["lock.pin"] = byteArrayOf(9) + ByteArray(80)
        model.setPin("2468")
        model.unlockWithPin()
        assertEquals("Could not unlock the records.", model.state.value.error)
    }

    @Test
    fun recoveryResetsThePinAndUnlocks() {
        val model = provisioned()
        model.showRecover(true)
        assertTrue(model.state.value.recovering)
        model.setRecoveryTyped(recovery)
        model.setPinConfirm("12")
        model.recoverAndResetPin()
        assertEquals("Choose a new 4–8 digit PIN.", model.state.value.error)
        model.setPinConfirm("1357")
        model.setRecoveryTyped("WRONG-CODE")
        model.recoverAndResetPin()
        assertEquals("Recovery code does not match.", model.state.value.error)
        model.setRecoveryTyped(recovery)
        model.recoverAndResetPin()
        assertTrue(model.state.value.unlocked)
        assertFalse(model.state.value.recovering)
        assertEquals(1, opened)
        val again = model()
        again.setPin("2468")
        again.unlockWithPin()
        assertFalse(again.state.value.unlocked)
        again.setPin("1357")
        again.unlockWithPin()
        assertTrue(again.state.value.unlocked)
    }

    @Test
    fun rotatingRecoveryNeedsThePinAndInvalidatesTheOldCode() {
        val model = unlocked()
        model.requestRotateRecovery()
        assertEquals(SensitiveLockAction.ROTATE_RECOVERY, model.state.value.pendingSensitiveAction)
        model.setPin("0000")
        model.confirmSensitiveAction()
        assertEquals("Incorrect PIN.", model.state.value.error)
        model.setPin("2468")
        model.confirmSensitiveAction()
        val code = checkNotNull(model.state.value.newRecoveryCode)
        assertNull(model.state.value.pendingSensitiveAction)
        model.clearNewRecovery()
        assertNull(model.state.value.newRecoveryCode)
        assertEquals(com.pirlruc.medsilo.domain.lock.Unlock.Wrong, keyring().unlockWithRecovery(recovery))
        assertEquals(com.pirlruc.medsilo.domain.lock.Unlock.Ok, keyring().unlockWithRecovery(code))
    }

    @Test
    fun aFailedRotationStillShowsTheNewCodeAndARetryReusesIt() {
        val model = unlocked()
        model.requestRotateRecovery()
        model.setPin("2468")
        store.failOn = "lock.recovery"
        model.confirmSensitiveAction()
        val shown = checkNotNull(model.state.value.newRecoveryCode)
        assertTrue(model.state.value.rotationUncertain)
        assertNull(model.state.value.error)
        assertNull(model.state.value.pendingSensitiveAction)
        store.failOn = null
        model.retryRotateRecovery()
        assertEquals(shown, model.state.value.newRecoveryCode)
        assertFalse(model.state.value.rotationUncertain)
        assertEquals(com.pirlruc.medsilo.domain.lock.Unlock.Ok, keyring().unlockWithRecovery(shown))
    }

    @Test
    fun changingThePinNeedsTheCurrentPinAndAValidNewOne() {
        val model = unlocked()
        model.requestChangePin()
        model.setPin("2468")
        model.setPinConfirm("")
        model.confirmSensitiveAction()
        assertEquals("Choose a new 4–8 digit PIN.", model.state.value.error)
        model.setPinConfirm("9753")
        store.failOn = "lock.pin"
        model.confirmSensitiveAction()
        assertEquals("Could not reset PIN.", model.state.value.error)
        store.failOn = null
        model.confirmSensitiveAction()
        assertEquals("PIN changed.", model.state.value.status)
        assertNull(model.state.value.pendingSensitiveAction)
        assertEquals(com.pirlruc.medsilo.domain.lock.Unlock.Wrong, keyring().unlockWithPin("2468"))
        assertEquals(com.pirlruc.medsilo.domain.lock.Unlock.Ok, keyring().unlockWithPin("9753"))
    }

    @Test
    fun cancellingASensitiveActionClearsTheFields() {
        val model = unlocked()
        model.requestToggleBiometric()
        model.setPin("1")
        model.cancelSensitiveAction()
        assertNull(model.state.value.pendingSensitiveAction)
        assertEquals("", model.state.value.pin)
        model.confirmSensitiveAction()
        assertNull(model.state.value.error)
    }

    @Test
    fun biometricEnableSealsAndDisableRemovesTheSlotAndKey() {
        val model = unlocked()
        model.requestToggleBiometric()
        model.setPin("2468")
        model.confirmSensitiveAction()
        assertTrue(model.state.value.pendingBiometricSeal)
        val cipher = checkNotNull(model.prepareBiometric())
        model.onBiometricSuccess(cipher)
        assertTrue(model.state.value.biometric)
        assertNotNull(store.slots["lock.biometric"])
        assertEquals("Biometric unlock enabled.", model.state.value.status)
        model.requestToggleBiometric()
        model.setPin("2468")
        model.confirmSensitiveAction()
        assertFalse(model.state.value.biometric)
        assertNull(store.slots["lock.biometric"])
        assertEquals(1, source.deletes)
    }

    @Test
    fun sealFailureLeavesBiometricsOff() {
        val model = setUpFresh(biometric = true)
        model.completeSetup()
        model.onBiometricSuccess(null)
        assertEquals("Could not store biometric unlock.", model.state.value.error)
        assertFalse(model.state.value.pendingBiometricSeal)
        assertNull(store.slots["lock.biometric"])
        model.cancelBiometricSeal()
        assertFalse(model.state.value.biometric)
    }

    @Test
    fun coldStartBiometricUnlockOpensTheMasterWithoutThePin() {
        val first = unlocked()
        first.requestToggleBiometric()
        first.setPin("2468")
        first.confirmSensitiveAction()
        first.onBiometricSuccess(checkNotNull(first.prepareBiometric()))
        opened = 0
        val cold = model()
        assertTrue(cold.state.value.biometric)
        cold.onBiometricSuccess(checkNotNull(cold.prepareBiometric()))
        assertTrue(cold.state.value.unlocked)
        assertEquals(1, opened)
    }

    @Test
    fun biometricMasterOfAnotherKeyringFallsBackToThePin() {
        val first = unlocked()
        first.requestToggleBiometric()
        first.setPin("2468")
        first.confirmSensitiveAction()
        first.onBiometricSuccess(checkNotNull(first.prepareBiometric()))
        store.slots["vault.default"] = ByteArray(80) { 1 }
        val cold = model()
        cold.onBiometricSuccess(checkNotNull(cold.prepareBiometric()))
        assertFalse(cold.state.value.unlocked)
        assertTrue(cold.state.value.pinFallback)
        assertEquals("Unlock with biometrics failed. Enter PIN.", cold.state.value.error)
    }

    @Test
    fun invalidatedBiometricKeyDropsTheSlotAndShowsThePin() {
        val first = unlocked()
        first.requestToggleBiometric()
        first.setPin("2468")
        first.confirmSensitiveAction()
        first.onBiometricSuccess(checkNotNull(first.prepareBiometric()))
        source.failure = KeyPermanentlyInvalidatedException("enrolled")
        val cold = model()
        assertNull(cold.prepareBiometric())
        assertNull(store.slots["lock.biometric"])
        assertEquals("Biometrics changed. Enter PIN.", cold.state.value.error)
        assertTrue(cold.state.value.pinFallback)
        assertFalse(cold.state.value.biometric)
        assertEquals(1, source.deletes)
    }

    @Test
    fun notAuthenticatedAndMissingPiecesKeepTheKeyAndShowThePin() {
        val first = unlocked()
        first.requestToggleBiometric()
        first.setPin("2468")
        first.confirmSensitiveAction()
        first.onBiometricSuccess(checkNotNull(first.prepareBiometric()))
        source.failure = android.security.keystore.UserNotAuthenticatedException()
        val cold = model()
        assertNull(cold.prepareBiometric())
        assertNotNull(store.slots["lock.biometric"])
        assertEquals(0, source.deletes)
        assertTrue(cold.state.value.biometric)
        source.failure = null
        assertNull(model(withBiometrics = false).prepareBiometric())
        store.slots.remove("lock.biometric")
        assertNull(model().prepareBiometric())
        cold.showPinFallback()
        assertTrue(cold.state.value.pinFallback)
        cold.setBiometricAvailable(true)
        assertTrue(cold.state.value.biometricAvailable)
    }

    @Test
    fun backgroundingShowsTheOverlayAndKeepsTheMasterUntilTheGraceEnds() {
        val model = unlocked()
        model.onAppBackgrounded()
        assertFalse(model.state.value.unlocked)
        assertEquals(0, closed)
        dispatcher.scheduler.advanceTimeBy(999L)
        model.onAppForegrounded()
        dispatcher.scheduler.advanceTimeBy(5_000L)
        assertEquals(0, closed)
        assertFalse(model.state.value.sessionEvicted)
    }

    @Test
    fun fifteenMinutesInTheBackgroundClosesTheSessionOnVirtualTime() {
        val keyring = keyring().also { it.provision("2468", recovery) }
        val model = model(keyring, graceMs = LockViewModel.SESSION_GRACE_MS)
        model.setPin("2468")
        model.unlockWithPin()
        assertTrue(keyring.isOpen())
        model.onAppBackgrounded()
        dispatcher.scheduler.advanceTimeBy(LockViewModel.SESSION_GRACE_MS)
        assertEquals(0, closed)
        dispatcher.scheduler.advanceTimeBy(1L)
        dispatcher.scheduler.runCurrent()
        assertEquals(1, closed)
        assertFalse(keyring.isOpen())
        assertTrue(model.state.value.sessionEvicted)
        model.setPin("2468")
        model.unlockWithPin()
        assertTrue(model.state.value.unlocked)
        assertFalse(model.state.value.sessionEvicted)
    }

    @Test
    fun graceDefaultIsFifteenMinutes() {
        assertEquals(15 * 60 * 1000L, LockViewModel.SESSION_GRACE_MS)
    }

    @Test
    fun externalUiAndBiometricPromptSuppressTheOverlay() {
        val model = unlocked()
        assertEquals(1, model.setExternalUiActive(true))
        assertTrue(model.state.value.externalUiActive)
        model.onAppBackgrounded()
        assertTrue(model.state.value.unlocked)
        assertEquals(0, model.setExternalUiActive(false))
        assertEquals(0, model.setExternalUiActive(false))
        model.setBiometricPromptActive(true)
        model.onAppBackgrounded()
        assertTrue(model.state.value.unlocked)
        model.setBiometricPromptActive(false)
        model.onAppBackgrounded()
        assertFalse(model.state.value.unlocked)
    }

    @Test
    fun backgroundBeforeSetupDoesNothingAndErrorsAreSettable() {
        val model = model()
        model.onAppBackgrounded()
        assertFalse(model.state.value.sessionEvicted)
        model.setError("x")
        assertEquals("x", model.state.value.error)
        assertEquals("fallback", model.userText(0, "fallback"))
    }

    private fun withBiometricSlot(): LockViewModel {
        val first = unlocked()
        first.requestToggleBiometric()
        first.setPin("2468")
        first.confirmSensitiveAction()
        first.onBiometricSuccess(checkNotNull(first.prepareBiometric()))
        return first
    }

    @Test
    fun biometricUnlockWithoutACipherOrSlotFallsBackToThePin() {
        withBiometricSlot()
        keyring().close()
        val cold = model()
        cold.onBiometricSuccess(null)
        assertTrue(cold.state.value.pinFallback)
        store.slots.remove("lock.biometric")
        val noSlot = model()
        noSlot.onBiometricSuccess(checkNotNull(SoftwareCipherSource().decrypt(ByteArray(12))))
        assertFalse(noSlot.state.value.unlocked)
        val noWrap = model(withBiometrics = false)
        noWrap.onBiometricSuccess(null)
        assertFalse(noWrap.state.value.unlocked)
    }

    @Test
    fun sealWithoutAMasterOrAWrapReportsFailure() {
        val locked = setUpFresh(biometric = true)
        locked.completeSetup()
        locked.cancelBiometricSeal()
        val noWrap = withBiometricsOff()
        noWrap.requestToggleBiometric()
        noWrap.setPin("2468")
        noWrap.confirmSensitiveAction()
        noWrap.onBiometricSuccess(SoftwareCipherSource().encrypt())
        assertEquals("Could not store biometric unlock.", noWrap.state.value.error)
        noWrap.requestToggleBiometric()
        noWrap.cancelSensitiveAction()
    }

    private fun withBiometricsOff(): LockViewModel {
        val keyring = keyring().also { it.provision("2468", recovery) }
        return model(keyring, withBiometrics = false).also {
            it.setPin("2468")
            it.unlockWithPin()
        }
    }

    @Test
    fun cancellingTheSealKeepsAnExistingSlotEnabled() {
        val model = withBiometricSlot()
        model.cancelBiometricSeal()
        assertTrue(model.state.value.biometric)
        val noWrap = withBiometricsOff()
        noWrap.requestToggleBiometric()
        noWrap.setPin("2468")
        noWrap.confirmSensitiveAction()
        noWrap.cancelBiometricSeal()
        assertFalse(noWrap.state.value.biometric)
    }

    @Test
    fun disablingBiometricsWithoutAWrapStillClearsTheSlot() {
        val model = withBiometricSlot()
        val noWrap = model(model.let { keyring() }, withBiometrics = false)
        noWrap.setPin("2468")
        noWrap.unlockWithPin()
        noWrap.requestToggleBiometric()
        noWrap.setPin("2468")
        noWrap.confirmSensitiveAction()
        assertNull(store.slots["lock.biometric"])
    }

    @Test
    fun storageExceptionsBecomeAnErrorMessage() {
        val model = provisioned()
        model.setPin("2468")
        store.crash = IllegalStateException("disk gone")
        model.unlockWithPin()
        assertEquals("disk gone", model.state.value.error)
        store.crash = IllegalStateException()
        model.unlockWithPin()
        assertEquals("Could not unlock the records.", model.state.value.error)
        assertFalse(model.state.value.working)
    }

    @Test
    fun backgroundingWhileLockedOrClosedDoesNothing() {
        provisioned()
        keyring().close()
        val model = model()
        model.onAppBackgrounded()
        dispatcher.scheduler.advanceTimeBy(5_000L)
        assertEquals(0, closed)
        assertFalse(model.state.value.sessionEvicted)
    }

    private fun failingOpen(keyring: Keyring, failure: Exception = IllegalStateException("synthetic: Migration didn't properly handle lab_result")) = LockViewModel(
        keyring = keyring,
        computation = dispatcher,
        openDatabase = { throw failure },
        closeSession = { closed += 1 },
        biometrics = BiometricMasterWrap(source),
    )

    @Test
    fun aDatabaseThatWillNotOpenLeavesTheAppFullyLockedWithAFixedMessage() {
        val keyring = keyring().also { it.provision("2468", recovery) }
        keyring.close()
        val model = failingOpen(keyring)
        model.setPin("2468")
        model.unlockWithPin()
        val state = model.state.value
        assertFalse(state.unlocked)
        assertFalse(keyring.isOpen())
        assertEquals(1, closed)
        assertEquals("Could not open the records. Nothing was changed.", state.error)
        assertEquals("", state.pin)
        assertFalse(state.working)
    }

    @Test
    fun aFailedOpenDuringSetupAlsoEndsLockedAndOffersTheUnlockScreen() {
        val keyring = keyring()
        val model = failingOpen(keyring)
        model.setPin("2468")
        model.setPinConfirm("2468")
        model.setRecoveryConfirm(true)
        model.completeSetup()
        assertFalse(model.state.value.unlocked)
        assertTrue(model.state.value.setupComplete)
        assertFalse(keyring.isOpen())
        assertEquals("Could not open the records. Nothing was changed.", model.state.value.error)
        val retry = model(keyring)
        retry.setPin("2468")
        retry.unlockWithPin()
        assertTrue(retry.state.value.unlocked)
    }

    // A reminder tap: parked in memory, handed out once and only while unlocked

    @Test
    fun onlyAnAliasOfHexCharactersIsParked() {
        val model = unlocked()
        listOf("", "ABCDEF", "xyz", "a".repeat(33), "abc def", "../x", "0123456789abcdef0123456789abcdeg").forEach {
            model.offerReminderAlias(it)
            assertNull(it, model.reminderAlias.value)
        }
        model.offerReminderAlias(null)
        assertNull(model.reminderAlias.value)
        model.offerReminderAlias("0123456789abcdef0123456789abcdef")
        assertEquals("0123456789abcdef0123456789abcdef", model.reminderAlias.value)
    }

    @Test
    fun theAliasIsNotHandedOutWhileLockedAndIsHandedOutOnceAfterUnlock() {
        val model = provisioned()
        model.offerReminderAlias("abcd")
        assertNull(model.takeReminderAlias())
        assertEquals("abcd", model.reminderAlias.value)
        model.setPin("2468")
        model.unlockWithPin()
        assertEquals("abcd", model.takeReminderAlias())
        assertNull(model.takeReminderAlias())
        assertNull(model.reminderAlias.value)
    }

    @Test
    fun evictingTheSessionForgetsAPendingAlias() {
        val model = unlocked()
        model.offerReminderAlias("abcd")
        model.onAppBackgrounded()
        dispatcher.scheduler.advanceTimeBy(5_000L)
        assertTrue(model.state.value.sessionEvicted)
        assertNull(model.reminderAlias.value)
    }

    @Test
    fun aBlockedInstallStaysBlockedAndTouchesNothing() {
        listOf(InstallState.OLD_INSTALL, InstallState.KEYS_LOST).forEach { reason ->
            val setUp = reason == InstallState.OLD_INSTALL
            if (setUp) assertTrue(keyring().provision("2468", recovery))
            val before = store.slots.mapValues { it.value.toList() }
            val blocked = model(state = reason)
            assertEquals(reason, blocked.state.value.blocked)
            assertEquals("", blocked.state.value.recoveryCode)
            blocked.setPin("2468")
            blocked.setPinConfirm("2468")
            blocked.setRecoveryConfirm(true)
            blocked.unlockWithPin()
            blocked.completeSetup()
            blocked.recoverAndResetPin()
            blocked.confirmSensitiveAction()
            assertNull(blocked.prepareBiometric())
            assertFalse(blocked.state.value.unlocked)
            assertEquals(0, opened)
            assertEquals(before, store.slots.mapValues { it.value.toList() })
            store.slots.clear()
        }
    }

    @Test
    fun aBlockedInstallNeverStartsTheBiometricPromptEvenWithAnEnrolledFingerprint() {
        val first = unlocked()
        first.requestToggleBiometric()
        first.setPin("2468")
        first.confirmSensitiveAction()
        first.onBiometricSuccess(checkNotNull(first.prepareBiometric()))
        val cold = model(state = InstallState.OLD_INSTALL)
        assertTrue(cold.state.value.biometric)
        assertNull(cold.prepareBiometric())
        assertFalse(cold.state.value.unlocked)
        // The same enrolled phone on a ready install does start it.
        assertNotNull(model(state = InstallState.READY).prepareBiometric())
    }

    @Test
    fun aReadyInstallIsNotBlocked() {
        assertNull(model(state = InstallState.READY).state.value.blocked)
        assertNull(model(state = InstallState.FRESH).state.value.blocked)
    }
}
