package com.pirlruc.medsilo.ui.lock

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.pirlruc.medsilo.AppContainer
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.domain.lock.AppLockCrypto
import com.pirlruc.medsilo.domain.lock.Keyring
import com.pirlruc.medsilo.domain.lock.Unlock
import com.pirlruc.medsilo.domain.person.InstallState
import com.pirlruc.medsilo.domain.reminder.Alias
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.Cipher
import kotlin.math.ceil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Settings change that must be confirmed with the current PIN. */
enum class SensitiveLockAction {
    ROTATE_RECOVERY,
    TOGGLE_BIOMETRIC,
    CHANGE_PIN,
}

data class LockUiState(
    val setupComplete: Boolean = false,
    val unlocked: Boolean = false,
    val pin: String = "",
    val pinConfirm: String = "",
    val recoveryCode: String = "",
    val recoveryConfirm: Boolean = false,
    val biometric: Boolean = false,
    val biometricAvailable: Boolean = false,
    val error: String? = null,
    val status: String? = null,
    val recovering: Boolean = false,
    val newRecoveryCode: String? = null,
    /** True when the write of [newRecoveryCode] failed: storage may hold the old or the new code, so the person keeps both. */
    val rotationUncertain: Boolean = false,
    val pendingSensitiveAction: SensitiveLockAction? = null,
    val pendingBiometricEnabled: Boolean = false,
    val working: Boolean = false,
    val pinFallback: Boolean = false,
    val pendingBiometricSeal: Boolean = false,
    val sessionEvicted: Boolean = false,
    val externalUiActive: Boolean = false,
    /**
     * Not null when the app must show a fixed explanation instead of setup or unlock: [InstallState.OLD_INSTALL] (made by
     * 0.5.0 or earlier) or [InstallState.KEYS_LOST] (records exist but the keys cannot be read). Nothing unlocks, prompts
     * for biometrics, or writes while it is set.
     */
    val blocked: InstallState? = null,
)

class LockViewModel(
    private val keyring: Keyring,
    private val computation: CoroutineDispatcher = Dispatchers.Default,
    private val openDatabase: () -> Unit = {},
    private val closeSession: () -> Unit = {},
    private val sessionGraceMs: Long = SESSION_GRACE_MS,
    private val biometrics: BiometricMasterWrap? = null,
    private val text: com.pirlruc.medsilo.ui.UiText = com.pirlruc.medsilo.ui.UiText(),
    installState: () -> InstallState = { InstallState.READY },
) : ViewModel() {
    private val _state = MutableStateFlow(
        LockUiState(
            setupComplete = keyring.isProvisioned(),
            biometric = keyring.biometricBlob() != null,
            blocked = installState().takeIf { it.blocked },
        ),
    )
    val state: StateFlow<LockUiState> = _state.asStateFlow()

    @Volatile
    private var biometricPromptActive: Boolean = false

    @Volatile
    private var externalUiDepth: Int = 0

    private val inFlight = AtomicBoolean(false)

    private var evictJob: Job? = null

    private val _reminderAlias = MutableStateFlow<String?>(null)

    /**
     * The alias a reminder tap asked for. In memory only: not saved state, not persisted, cleared on session eviction and
     * when consumed. It is read only through [takeReminderAlias], which hands it out after unlock.
     */
    val reminderAlias: StateFlow<String?> = _reminderAlias.asStateFlow()

    /** Remembers the alias from a notification tap when it is 1 to 32 lower-case hex characters; anything else is ignored. */
    fun offerReminderAlias(alias: String?) {
        _reminderAlias.value = alias?.takeIf(Alias::isValid)
    }

    /** The pending alias, once, and only while unlocked; null (and nothing cleared) while the app is locked. */
    fun takeReminderAlias(): String? {
        if (!_state.value.unlocked) return null
        val alias = _reminderAlias.value
        _reminderAlias.value = null
        return alias
    }

    init {
        if (!_state.value.setupComplete && _state.value.blocked == null) {
            _state.update { it.copy(recoveryCode = AppLockCrypto.generateRecoveryCode()) }
        }
    }

    fun setPin(value: String) = _state.update { it.copy(pin = digits(value), error = null) }

    fun setPinConfirm(value: String) = _state.update { it.copy(pinConfirm = digits(value), error = null) }

    fun setRecoveryTyped(value: String) = _state.update { it.copy(pin = value, error = null) }

    fun setRecoveryConfirm(value: Boolean) = _state.update { it.copy(recoveryConfirm = value) }

    fun setBiometric(value: Boolean) = _state.update { it.copy(biometric = value) }

    fun setBiometricAvailable(value: Boolean) = _state.update { it.copy(biometricAvailable = value) }

    fun showRecover(value: Boolean) = _state.update { it.copy(recovering = value, pin = "", pinConfirm = "", error = null) }

    fun setError(message: String?) = _state.update { it.copy(error = message) }

    internal fun userText(id: Int, english: String): String = text.get(id, english)

    private fun digits(value: String): String = value.filter { ch -> ch.isDigit() }.take(AppLockCrypto.PIN_MAX_LENGTH)

    fun setBiometricPromptActive(active: Boolean) {
        biometricPromptActive = active
    }

    fun setExternalUiActive(active: Boolean): Int {
        if (active) {
            externalUiDepth += 1
        } else {
            externalUiDepth = (externalUiDepth - 1).coerceAtLeast(0)
        }
        val busy = externalUiDepth > 0
        _state.update { it.copy(externalUiActive = busy) }
        return externalUiDepth
    }

    fun onAppBackgrounded() {
        val current = _state.value
        if (!current.setupComplete) return
        if (!overlaySuppressed() && current.unlocked) {
            _state.update { overlayLock(it) }
        }
        if (keyring.isOpen()) scheduleSessionEviction()
    }

    fun onAppForegrounded() {
        retainSessionTimer()
    }

    private fun retainSessionTimer() {
        evictJob?.cancel()
        evictJob = null
    }

    private fun overlaySuppressed(): Boolean = biometricPromptActive || externalUiDepth > 0

    private fun overlayLock(state: LockUiState): LockUiState = state.copy(
        unlocked = false,
        pin = "",
        pinConfirm = "",
        pendingSensitiveAction = null,
        error = null,
        pinFallback = false,
    )

    private fun scheduleSessionEviction() {
        retainSessionTimer()
        evictJob =
            viewModelScope.launch {
                delay(sessionGraceMs)
                closeSession()
                keyring.close()
                _reminderAlias.value = null
                _state.update { overlayLock(it).copy(sessionEvicted = true) }
            }
    }

    private fun sessionRetained() {
        retainSessionTimer()
        _state.update { it.copy(sessionEvicted = false) }
    }

    fun completeSetup() {
        runLockAction { saveSetup() }
    }

    fun unlockWithPin() {
        runLockAction { tryUnlockWithPin() }
    }

    fun showPinFallback() {
        _state.update { it.copy(pinFallback = true, error = null) }
    }

    /**
     * Cipher for the biometric prompt: seal when enabling, open when unlocking. Null when the
     * prompt must not start; the PIN screen then explains why.
     */
    fun prepareBiometric(): Cipher? {
        if (_state.value.blocked != null) return null
        val bio = biometrics
        val blob = keyring.biometricBlob()
        val sealing = _state.value.pendingBiometricSeal
        val prepared = when {
            bio == null -> Prepared.NeedsPin
            sealing -> bio.prepareSeal()
            blob == null -> Prepared.NeedsPin
            else -> bio.prepareOpen(blob)
        }
        return when (prepared) {
            is Prepared.Ready -> prepared.cipher
            Prepared.Invalidated -> {
                keyring.setBiometricBlob(null)
                biometricFallback(R.string.lock_bio_changed, "Biometrics changed. Enter PIN.", biometric = false)
            }
            Prepared.NeedsPin -> biometricFallback(R.string.lock_bio_pin, "Unlock with biometrics failed. Enter PIN.", biometric = !sealing)
        }
    }

    private fun biometricFallback(id: Int, english: String, biometric: Boolean): Cipher? {
        _state.update {
            it.copy(error = text.get(id, english), pinFallback = true, pendingBiometricSeal = false, biometric = biometric && it.biometric)
        }
        return null
    }

    /** The prompt succeeded with [cipher], which was returned by [prepareBiometric]. */
    fun onBiometricSuccess(cipher: Cipher?) {
        if (_state.value.pendingBiometricSeal) {
            sealBiometric(cipher)
        } else {
            unlockWithBiometric(cipher)
        }
    }

    private fun sealBiometric(cipher: Cipher?) {
        val master = keyring.masterForSeal()
        val blob = try {
            if (cipher == null || master == null) null else biometrics?.seal(cipher, master)
        } finally {
            master?.fill(0)
        }
        if (blob == null || !keyring.setBiometricBlob(blob)) {
            _state.update {
                it.copy(
                    error = text.get(R.string.lock_bio_store, "Could not store biometric unlock."),
                    pendingBiometricSeal = false,
                    biometric = false,
                )
            }
            return
        }
        _state.update {
            it.copy(
                pendingBiometricSeal = false,
                biometric = true,
                status = text.get(R.string.lock_bio_enabled, "Biometric unlock enabled."),
                error = null,
            )
        }
    }

    private fun unlockWithBiometric(cipher: Cipher?) {
        val blob = keyring.biometricBlob()
        val master = if (cipher == null || blob == null) null else biometrics?.open(cipher, blob)
        if (master == null) {
            biometricFallback(R.string.lock_bio_pin, "Unlock with biometrics failed. Enter PIN.", biometric = true)
            return
        }
        runLockAction {
            try {
                when (keyring.unlockWithMaster(master)) {
                    Unlock.Ok -> finishUnlock()
                    else -> biometricFallback(R.string.lock_bio_pin, "Unlock with biometrics failed. Enter PIN.", biometric = true)
                }
            } finally {
                master.fill(0)
            }
        }
    }

    fun cancelBiometricSeal() {
        val keep = keyring.biometricBlob() != null
        _state.update { it.copy(pendingBiometricSeal = false, biometric = keep) }
    }

    fun recoverAndResetPin() {
        runLockAction { applyRecovery() }
    }

    fun requestRotateRecovery() = requestSensitive(SensitiveLockAction.ROTATE_RECOVERY)

    fun requestChangePin() = requestSensitive(SensitiveLockAction.CHANGE_PIN)

    fun requestToggleBiometric() {
        val target = !_state.value.biometric
        _state.update { it.copy(pendingBiometricEnabled = target) }
        requestSensitive(SensitiveLockAction.TOGGLE_BIOMETRIC)
    }

    private fun requestSensitive(action: SensitiveLockAction) {
        _state.update { it.copy(pendingSensitiveAction = action, pin = "", pinConfirm = "", error = null, status = null) }
    }

    fun cancelSensitiveAction() {
        _state.update { it.copy(pendingSensitiveAction = null, pin = "", pinConfirm = "", error = null) }
    }

    fun confirmSensitiveAction() {
        runLockAction { applySensitiveAction() }
    }

    private fun runLockAction(block: () -> Unit) {
        if (_state.value.blocked != null || !inFlight.compareAndSet(false, true)) return
        viewModelScope.launch(computation) {
            _state.update { it.copy(working = true, error = null) }
            try {
                block()
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                _state.update { it.copy(error = error.message ?: text.get(R.string.lock_unlock_failed, "Could not unlock the records.")) }
            } finally {
                inFlight.set(false)
                _state.update { it.copy(working = false) }
            }
        }
    }

    fun clearNewRecovery() = _state.update { it.copy(newRecoveryCode = null, rotationUncertain = false, status = null) }

    /** Writes the code that is already shown again, so a failed rotation never leaves the person with a third code. */
    fun retryRotateRecovery() {
        val code = _state.value.newRecoveryCode ?: return
        runLockAction { storeRecovery(code) }
    }

    /**
     * Opens the database. When that fails (a migration, a damaged file) the app ends fully locked: the session is
     * closed, the keyring is closed, and the person sees a fixed message instead of the raw error. Returns false then.
     */
    private fun openOrStayLocked(): Boolean {
        try {
            openDatabase()
            return true
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            closeSession()
            keyring.close()
            _state.update {
                overlayLock(it).copy(
                    setupComplete = keyring.isProvisioned(),
                    error = text.get(R.string.lock_open_failed, "Could not open the records. Nothing was changed."),
                )
            }
            return false
        }
    }

    private fun finishUnlock() {
        if (!openOrStayLocked()) return
        sessionRetained()
        _state.update { it.copy(unlocked = true, pin = "", pinConfirm = "", error = null, pinFallback = false, recovering = false) }
    }

    private fun tryUnlockWithPin() {
        val error = authenticatePin(_state.value.pin)
        if (error != null) {
            _state.update { it.copy(error = error) }
            return
        }
        finishUnlock()
    }

    private fun saveSetup() {
        val current = _state.value
        val error = setupValidationError(current)
        if (error != null) {
            _state.update { it.copy(error = error) }
            return
        }
        if (!keyring.provision(current.pin, current.recoveryCode)) {
            _state.update { it.copy(error = text.get(R.string.lock_store_failed, "Could not store the lock.")) }
            return
        }
        if (!openOrStayLocked()) return
        sessionRetained()
        _state.update {
            it.copy(
                setupComplete = true,
                unlocked = true,
                pin = "",
                pinConfirm = "",
                error = null,
                pendingBiometricSeal = current.biometric,
                biometric = false,
            )
        }
    }

    private fun setupValidationError(current: LockUiState): String? = when {
        !AppLockCrypto.pinOk(current.pin) -> text.get(R.string.lock_pin_digits, "PIN must be 4–8 digits.")
        current.pin != current.pinConfirm -> text.get(R.string.lock_pin_mismatch, "PIN confirmation does not match.")
        !current.recoveryConfirm -> text.get(R.string.lock_confirm_recovery, "Confirm that you saved the recovery code.")
        else -> null
    }

    private fun applyRecovery() {
        val current = _state.value
        if (!AppLockCrypto.pinOk(current.pinConfirm)) {
            _state.update { it.copy(error = text.get(R.string.lock_new_pin, "Choose a new 4–8 digit PIN.")) }
            return
        }
        val result = keyring.resetPin(current.pin, current.pinConfirm)
        if (result != Unlock.Ok) {
            _state.update { it.copy(error = unlockMessage(result, R.string.lock_recovery_mismatch, "Recovery code does not match.")) }
            return
        }
        finishUnlock()
    }

    private fun applySensitiveAction() {
        val current = _state.value
        val action = current.pendingSensitiveAction ?: return
        val error = authenticatePin(current.pin)
        if (error != null) {
            _state.update { it.copy(error = error) }
            return
        }
        when (action) {
            SensitiveLockAction.ROTATE_RECOVERY -> rotateRecoveryAfterPin()
            SensitiveLockAction.TOGGLE_BIOMETRIC -> toggleBiometricAfterPin(current.pendingBiometricEnabled)
            SensitiveLockAction.CHANGE_PIN -> changePinAfterPin(current.pinConfirm)
        }
    }

    private fun rotateRecoveryAfterPin() = storeRecovery(AppLockCrypto.generateRecoveryCode())

    /**
     * Seals [code] as the recovery code. A false answer can leave either the old or the new code on storage, so [code] is
     * shown anyway and the person is told to keep both until a retry succeeds.
     */
    private fun storeRecovery(code: String) {
        val stored = keyring.rotateRecovery(code)
        _state.update {
            it.copy(
                pendingSensitiveAction = null,
                pin = "",
                error = null,
                newRecoveryCode = code,
                rotationUncertain = !stored,
                status = if (stored) {
                    text.get(R.string.lock_rotated, "Save this new recovery code. The previous code no longer works.")
                } else {
                    text.get(
                        R.string.lock_rotate_uncertain,
                        "The new code may or may not be active. Keep both your old and your new recovery code, because either may be the one that works.",
                    )
                },
            )
        }
    }

    private fun changePinAfterPin(newPin: String) {
        if (!AppLockCrypto.pinOk(newPin)) {
            _state.update { it.copy(error = text.get(R.string.lock_new_pin, "Choose a new 4–8 digit PIN.")) }
            return
        }
        if (!keyring.changePin(newPin)) {
            _state.update { it.copy(error = text.get(R.string.lock_reset_pin, "Could not reset PIN.")) }
            return
        }
        _state.update {
            it.copy(
                pendingSensitiveAction = null,
                pin = "",
                pinConfirm = "",
                error = null,
                status = text.get(R.string.lock_pin_changed, "PIN changed."),
            )
        }
    }

    private fun toggleBiometricAfterPin(enabled: Boolean) {
        if (enabled) {
            _state.update { it.copy(pendingSensitiveAction = null, pin = "", error = null, pendingBiometricSeal = true) }
            return
        }
        keyring.setBiometricBlob(null)
        biometrics?.delete()
        _state.update {
            it.copy(
                pendingSensitiveAction = null,
                pin = "",
                error = null,
                biometric = false,
                pendingBiometricSeal = false,
                status = text.get(R.string.lock_bio_disabled, "Biometric unlock disabled."),
            )
        }
    }

    private fun authenticatePin(pin: String): String? {
        if (!AppLockCrypto.pinOk(pin)) return text.get(R.string.lock_enter_pin, "Enter a 4–8 digit PIN.")
        val result = keyring.unlockWithPin(pin)
        return if (result == Unlock.Ok) null else unlockMessage(result, R.string.lock_incorrect_pin, "Incorrect PIN.")
    }

    private fun unlockMessage(result: Unlock, wrongId: Int, wrongEnglish: String): String = when (result) {
        Unlock.Ok, Unlock.Wrong -> failedSecretMessage(text.get(wrongId, wrongEnglish))
        is Unlock.LockedOut -> lockoutMessage(result.ms)
        Unlock.Unsupported -> text.get(R.string.lock_unlock_failed, "Could not unlock the records.")
    }

    private fun failedSecretMessage(mismatch: String): String {
        val remaining = keyring.lockoutRemainingMs()
        return if (remaining > 0L) lockoutMessage(remaining) else mismatch
    }

    private fun lockoutMessage(remainingMs: Long): String {
        val seconds = ceil(remainingMs / 1000.0).toInt().coerceAtLeast(1)
        return text.get(R.string.lock_too_many, "Too many attempts. Try again in %1\$d second(s).", seconds)
    }

    companion object {
        const val SESSION_GRACE_MS: Long = 15 * 60 * 1000L

        fun factory(container: AppContainer): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                LockViewModel(
                    keyring = container.keyring,
                    openDatabase = container::openDatabase,
                    closeSession = container::closeDatabase,
                    biometrics = container.biometrics,
                    text = com.pirlruc.medsilo.ui.UiText(container.application.resources),
                    installState = container::installState,
                )
            }
        }
    }
}
