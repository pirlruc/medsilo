package com.pirlruc.medsilo.ui.lock

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.pirlruc.medsilo.AppContainer
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.data.security.AppLockRepository
import com.pirlruc.medsilo.data.security.AppLockStore
import com.pirlruc.medsilo.data.security.DatabaseKeySession
import com.pirlruc.medsilo.data.security.DatabaseKeyStore
import com.pirlruc.medsilo.domain.lock.AppLockCrypto
import com.pirlruc.medsilo.domain.person.PersonRegistry
import java.util.concurrent.atomic.AtomicBoolean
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
    val pendingSensitiveAction: SensitiveLockAction? = null,
    val pendingBiometricEnabled: Boolean = false,
    val wrapUpgradeRequired: Boolean = false,
    val upgradeRecovery: String = "",
    val upgradeRecoveryConfirm: Boolean = false,
    val working: Boolean = false,
    val pinFallback: Boolean = false,
    val pendingBiometricSeal: Boolean = false,
    val sessionEvicted: Boolean = false,
    val externalUiActive: Boolean = false,
)

class LockViewModel(
    private val store: AppLockRepository,
    private val computation: CoroutineDispatcher = Dispatchers.Default,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val keys: DatabaseKeySession? = null,
    private val openDatabase: () -> Unit = {},
    private val evictDatabase: () -> Unit = {},
    private val sessionGraceMs: Long = SESSION_GRACE_MS,
    private val currentPerson: () -> String = { PersonRegistry.DEFAULT_ID },
    private val text: com.pirlruc.medsilo.ui.UiText = com.pirlruc.medsilo.ui.UiText(),
) : ViewModel() {
    private val _state = MutableStateFlow(LockUiState(setupComplete = store.isSetup(), biometric = store.biometricEnabled()))
    val state: StateFlow<LockUiState> = _state.asStateFlow()

    @Volatile
    private var biometricPromptActive: Boolean = false

    @Volatile
    private var externalUiDepth: Int = 0

    @Volatile
    private var pendingUpgradePin: String? = null

    private val inFlight = AtomicBoolean(false)

    private var evictJob: Job? = null

    init {
        if (!_state.value.setupComplete) {
            _state.update { it.copy(recoveryCode = AppLockCrypto.generateRecoveryCode()) }
        }
    }

    fun setPin(value: String) = _state.update { it.copy(pin = value.filter { ch -> ch.isDigit() }.take(8), error = null) }

    fun setPinConfirm(value: String) = _state.update { it.copy(pinConfirm = value.filter { ch -> ch.isDigit() }.take(8), error = null) }

    fun setRecoveryTyped(value: String) = _state.update { it.copy(pin = value, error = null) }

    fun setRecoveryConfirm(value: Boolean) = _state.update { it.copy(recoveryConfirm = value) }

    fun setUpgradeRecoveryConfirm(value: Boolean) = _state.update { it.copy(upgradeRecoveryConfirm = value, error = null) }

    fun setBiometric(value: Boolean) = _state.update { it.copy(biometric = value) }

    fun setBiometricAvailable(value: Boolean) = _state.update { it.copy(biometricAvailable = value) }

    fun showRecover(value: Boolean) = _state.update { it.copy(recovering = value, pin = "", error = null) }

    fun setError(message: String?) = _state.update { it.copy(error = message) }

    internal fun userText(id: Int, english: String): String = text.get(id, english)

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
        if (keys?.isSessionOpen() == true) scheduleSessionEviction()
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
                pendingUpgradePin = null
                evictDatabase()
                _state.update { sessionEvictedLock(it) }
            }
    }

    private fun sessionEvictedLock(state: LockUiState): LockUiState = overlayLock(state).copy(
        sessionEvicted = true,
        wrapUpgradeRequired = false,
        upgradeRecovery = "",
        upgradeRecoveryConfirm = false,
    )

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

    /** Close the unlocked UI after the container has switched vaults. The new vault uses its own PIN. */
    fun lockForPersonSwitch() {
        _state.update {
            overlayLock(it).copy(
                pin = "",
                error = null,
                recovering = false,
                setupComplete = store.isSetup(),
            )
        }
    }

    fun unlockWithBiometric() {
        if (keys != null && !keys.isSessionOpen()) {
            _state.update {
                it.copy(error = text.get(R.string.lock_bio_pin, "Unlock with biometrics failed. Enter PIN."), pinFallback = true)
            }
            return
        }
        runLockAction {
            store.clearUnlockFailures()
            openDatabase()
            sessionRetained()
            _state.update { it.copy(unlocked = true, error = null, pinFallback = false) }
        }
    }

    fun unlockWithUnwrappedKey(key: ByteArray) {
        val owned = key.copyOf()
        runLockAction {
            try {
                acceptUnwrappedKey(owned)
            } finally {
                owned.fill(0)
            }
        }
    }

    private fun acceptUnwrappedKey(key: ByteArray) {
        val gate = keys
        if (gate != null && !gate.unlockWithUnwrappedKey(key)) {
            _state.update {
                it.copy(error = text.get(R.string.lock_bio_pin, "Unlock with biometrics failed. Enter PIN."), pinFallback = true)
            }
            return
        }
        store.clearUnlockFailures()
        openDatabase()
        sessionRetained()
        _state.update { it.copy(unlocked = true, error = null, pinFallback = false) }
    }

    fun showPinFallback() {
        _state.update { it.copy(pinFallback = true, error = null) }
    }

    fun sessionKeyCopy(): ByteArray? = keys?.sessionKeyOrNull()

    fun biometricWrapBlob(): ByteArray? = keys?.biometricWrapBlob()

    fun personId(): String = currentPerson()

    fun finishBiometricSeal(blob: ByteArray) {
        val stored = keys?.persistBiometricWrap(blob) ?: true
        if (!stored || !store.setBiometricEnabled(true)) {
            keys?.persistBiometricWrap(null)
            _state.update {
                it.copy(error = text.get(R.string.lock_bio_store, "Could not store biometric unlock."), pendingBiometricSeal = false)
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

    fun dropBiometricWrap() {
        keys?.persistBiometricWrap(null)
    }

    fun cancelBiometricSeal() {
        val keep = store.biometricEnabled()
        _state.update { it.copy(pendingBiometricSeal = false, biometric = keep) }
    }

    fun recoverAndResetPin() {
        runLockAction { applyRecovery() }
    }

    fun completeWrapUpgrade() {
        runLockAction { persistWrapUpgrade() }
    }

    fun requestRotateRecovery() {
        _state.update {
            it.copy(pendingSensitiveAction = SensitiveLockAction.ROTATE_RECOVERY, pin = "", error = null, status = null)
        }
    }

    fun requestToggleBiometric() {
        val target = !_state.value.biometric
        _state.update {
            it.copy(
                pendingSensitiveAction = SensitiveLockAction.TOGGLE_BIOMETRIC,
                pendingBiometricEnabled = target,
                pin = "",
                error = null,
                status = null,
            )
        }
    }

    fun cancelSensitiveAction() {
        _state.update { it.copy(pendingSensitiveAction = null, pin = "", error = null) }
    }

    fun confirmSensitiveAction() {
        runLockAction { applySensitiveAction() }
    }

    private fun runLockAction(block: () -> Unit) {
        if (!inFlight.compareAndSet(false, true)) return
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

    fun clearNewRecovery() = _state.update { it.copy(newRecoveryCode = null, status = null) }

    private fun tryUnlockWithPin() {
        val pin = _state.value.pin
        val error = authenticatePin(pin)
        if (error != null) {
            _state.update { it.copy(error = error) }
            return
        }
        if (!unwrapDatabaseForPin(pin)) return
        sessionRetained()
        val needsSeal = store.biometricEnabled() && keys?.biometricWrapBlob() == null
        _state.update {
            it.copy(unlocked = !it.wrapUpgradeRequired, pin = "", error = null, pendingBiometricSeal = needsSeal)
        }
    }

    private fun unwrapDatabaseForPin(pin: String): Boolean {
        val gate = keys ?: return true
        if (!gate.unlockWithPin(pin)) {
            _state.update { it.copy(error = text.get(R.string.lock_unlock_failed, "Could not unlock the records.")) }
            return false
        }
        if (gate.needsWrapUpgrade()) {
            pendingUpgradePin = pin
            _state.update {
                it.copy(
                    wrapUpgradeRequired = true,
                    upgradeRecovery = AppLockCrypto.generateRecoveryCode(),
                    upgradeRecoveryConfirm = false,
                    pin = "",
                    error = null,
                )
            }
            return true
        }
        openDatabase()
        return true
    }

    private fun saveSetup() {
        val current = _state.value
        val error = setupValidationError(current)
        if (error != null) {
            _state.update { it.copy(error = error) }
            return
        }
        if (!persistSetup(current)) return
        openDatabase()
        sessionRetained()
        _state.update {
            it.copy(
                setupComplete = true,
                unlocked = true,
                pin = "",
                pinConfirm = "",
                error = null,
                pendingBiometricSeal = current.biometric,
            )
        }
    }

    private fun setupValidationError(current: LockUiState): String? {
        if (!AppLockCrypto.pinOk(current.pin) || current.pin != current.pinConfirm) {
            return if (!AppLockCrypto.pinOk(
                    current.pin,
                )
            ) {
                text.get(
                    R.string.lock_pin_digits,
                    "PIN must be 4–8 digits.",
                )
            } else {
                text.get(R.string.lock_pin_mismatch, "PIN confirmation does not match.")
            }
        }
        if (!current.recoveryConfirm) return text.get(R.string.lock_confirm_recovery, "Confirm that you saved the recovery code.")
        return null
    }

    private fun persistSetup(current: LockUiState): Boolean {
        keys?.discardOrphanWraps()
        productionStores()?.let { (dbKeys, lock) ->
            if (dbKeys.provisionWithLock(lock, current.pin, current.recoveryCode)) return true
            _state.update { it.copy(error = text.get(R.string.lock_store_failed, "Could not store the lock.")) }
            return false
        }
        return persistSetupTwoStep(current)
    }

    private fun persistSetupTwoStep(current: LockUiState): Boolean {
        if (keys != null && !keys.provision(current.pin, current.recoveryCode)) {
            _state.update { it.copy(error = text.get(R.string.lock_wrap_failed, "Could not wrap the database key.")) }
            return false
        }
        if (store.setup(current.pin, current.recoveryCode, biometric = false)) return true
        keys?.evictSession()
        keys?.discardOrphanWraps()
        _state.update { it.copy(error = text.get(R.string.lock_store_failed, "Could not store the lock.")) }
        return false
    }

    private fun applyRecovery() {
        val current = _state.value
        val error = recoveryUnlockError(current) ?: recoverDatabase(current)
        if (error != null) {
            _state.update { it.copy(error = error) }
            return
        }
        store.clearUnlockFailures()
        openDatabase()
        sessionRetained()
        _state.update { it.copy(unlocked = true, recovering = false, pin = "", pinConfirm = "", error = null) }
    }

    private fun recoverDatabase(current: LockUiState): String? {
        val gate = keys
        if (gate != null &&
            !gate.unlockWithRecovery(current.pin)
        ) {
            return text.get(R.string.lock_unlock_failed, "Could not unlock the records.")
        }
        productionStores()?.let { (dbKeys, lock) -> return recoverDatabaseAtomic(dbKeys, lock, current) }
        return recoverDatabaseTwoStep(gate, current)
    }

    private fun recoverDatabaseAtomic(dbKeys: DatabaseKeyStore, lock: AppLockStore, current: LockUiState): String? {
        if (dbKeys.needsWrapUpgrade()) {
            return wrapOrError(dbKeys.finishLegacyMigrationWithPinHash(lock, current.pinConfirm, current.pin))
        }
        return if (dbKeys.rewrapPinWithLock(lock, current.pinConfirm)) null else text.get(R.string.lock_reset_pin, "Could not reset PIN.")
    }

    private fun recoverDatabaseTwoStep(gate: DatabaseKeySession?, current: LockUiState): String? {
        if (gate != null) rewrapAfterRecovery(gate, current)?.let { return it }
        if (store.resetPin(current.pinConfirm)) return null
        keys?.rollbackLastWrap()
        return text.get(R.string.lock_reset_pin, "Could not reset PIN.")
    }

    private fun recoveryUnlockError(current: LockUiState): String? {
        lockoutError()?.let { return it }
        if (!store.verifyRecovery(current.pin)) {
            store.recordFailedUnlock(nowMs())
            return failedSecretMessage(text.get(R.string.lock_recovery_mismatch, "Recovery code does not match."))
        }
        if (!AppLockCrypto.pinOk(current.pinConfirm)) return text.get(R.string.lock_new_pin, "Choose a new 4–8 digit PIN.")
        return null
    }

    private fun rewrapAfterRecovery(gate: DatabaseKeySession, current: LockUiState): String? {
        if (gate.needsWrapUpgrade()) {
            if (gate.finishLegacyMigration(current.pinConfirm, current.pin)) return null
            return text.get(R.string.lock_wrap_failed, "Could not wrap the database key.")
        }
        if (gate.rewrapPin(current.pinConfirm)) return null
        return text.get(R.string.lock_rewrap_failed, "Could not rewrap the database key.")
    }

    private fun persistWrapUpgrade() {
        val error = wrapUpgradeError()
        if (error != null) {
            _state.update { it.copy(error = error) }
            return
        }
        pendingUpgradePin = null
        openDatabase()
        sessionRetained()
        _state.update {
            it.copy(wrapUpgradeRequired = false, unlocked = true, upgradeRecoveryConfirm = false, error = null)
        }
    }

    private fun wrapUpgradeError(): String? {
        val pin = pendingUpgradePin
        val gate = keys
        val current = _state.value
        if (pin == null || gate == null) return text.get(R.string.lock_upgrade_pin, "Unlock with your PIN to finish this upgrade.")
        if (!current.upgradeRecoveryConfirm) {
            return text.get(
                R.string.lock_confirm_new_recovery,
                "Confirm that you saved the new recovery code.",
            )
        }
        return persistMigratedWraps(gate, pin, current.upgradeRecovery)
    }

    private fun persistMigratedWraps(gate: DatabaseKeySession, pin: String, recovery: String): String? {
        productionStores()?.let { (dbKeys, lock) ->
            return wrapOrError(dbKeys.finishLegacyMigrationWithRecoveryHash(lock, pin, recovery))
        }
        return persistMigratedWrapsTwoStep(gate, pin, recovery)
    }

    private fun persistMigratedWrapsTwoStep(gate: DatabaseKeySession, pin: String, recovery: String): String? {
        if (!gate.finishLegacyMigration(pin, recovery)) return text.get(R.string.lock_wrap_failed, "Could not wrap the database key.")
        if (store.rotateRecovery(recovery)) return null
        gate.rollbackLastWrap()
        return text.get(R.string.lock_store_recovery, "Could not store the new recovery code.")
    }

    private fun wrapOrError(ok: Boolean): String? =
        if (ok) null else text.get(R.string.lock_wrap_failed, "Could not wrap the database key.")

    private fun productionStores(): Pair<DatabaseKeyStore, AppLockStore>? {
        val dbKeys = keys as? DatabaseKeyStore
        val lock = store as? AppLockStore
        return if (dbKeys != null && lock != null) dbKeys to lock else null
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
            SensitiveLockAction.TOGGLE_BIOMETRIC -> persistBiometricAfterPin(current.pendingBiometricEnabled)
        }
    }

    private fun rotateRecoveryAfterPin() {
        val code = AppLockCrypto.generateRecoveryCode()
        if (!persistRotatedRecovery(code)) return
        _state.update {
            it.copy(
                pendingSensitiveAction = null,
                pin = "",
                error = null,
                newRecoveryCode = code,
                status = text.get(R.string.lock_rotated, "Save this new recovery code. The previous code no longer works."),
            )
        }
    }

    private fun persistRotatedRecovery(code: String): Boolean {
        productionStores()?.let { (dbKeys, lock) ->
            if (dbKeys.rewrapRecoveryWithLock(lock, code)) return true
            _state.update { it.copy(error = text.get(R.string.lock_rotate_failed, "Could not rotate recovery code.")) }
            return false
        }
        return persistRotatedRecoveryTwoStep(code)
    }

    private fun persistRotatedRecoveryTwoStep(code: String): Boolean {
        if (keys != null && !keys.rewrapRecovery(code)) {
            _state.update { it.copy(error = text.get(R.string.lock_rewrap_failed, "Could not rewrap the database key.")) }
            return false
        }
        if (store.rotateRecovery(code)) return true
        keys?.rollbackLastWrap()
        _state.update { it.copy(error = text.get(R.string.lock_rotate_failed, "Could not rotate recovery code.")) }
        return false
    }

    private fun persistBiometricAfterPin(enabled: Boolean) {
        if (!enabled) {
            keys?.persistBiometricWrap(null)
            BiometricKeyWrap.deleteKey(personId())
            store.setBiometricEnabled(false)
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
            return
        }
        _state.update {
            it.copy(
                pendingSensitiveAction = null,
                pin = "",
                error = null,
                pendingBiometricSeal = true,
            )
        }
    }

    private fun authenticatePin(pin: String): String? {
        if (!AppLockCrypto.pinOk(pin)) return text.get(R.string.lock_enter_pin, "Enter a 4–8 digit PIN.")
        lockoutError()?.let { return it }
        if (!store.verifyPin(pin)) {
            store.recordFailedUnlock(nowMs())
            return failedSecretMessage(text.get(R.string.lock_incorrect_pin, "Incorrect PIN."))
        }
        store.clearUnlockFailures()
        return null
    }

    private fun lockoutError(): String? {
        val remaining = store.lockoutRemaining(nowMs())
        return if (remaining > 0L) lockoutMessage(remaining) else null
    }

    private fun failedSecretMessage(mismatch: String): String {
        val remaining = store.lockoutRemaining(nowMs())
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
                    store = container.lockStore,
                    keys = container.keys,
                    openDatabase = container::openDatabase,
                    evictDatabase = container::closeDatabase,
                    currentPerson = { container.personSelection.id },
                    text = com.pirlruc.medsilo.ui.UiText(container.application.resources),
                )
            }
        }
    }
}
