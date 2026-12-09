package com.pirlruc.medsilo.data.security

import com.pirlruc.medsilo.domain.lock.Aead
import com.pirlruc.medsilo.domain.lock.AesGcmAead

/** Keystore alias per build type. Debug never reads the release alias. */
internal object PrefsKeyAlias {
    const val DEBUG: String = "com.pirlruc.medsilo.prefs_aes256_gcm.debug"
    const val RELEASE: String = "com.pirlruc.medsilo.prefs_aes256_gcm.release"

    fun current(debug: Boolean): String = if (debug) DEBUG else RELEASE
}

/** Keystore AES-256-GCM [Aead] for [SecurePreferences]; the key is created on first use and never leaves the Keystore. */
internal class AndroidKeystoreAesGcmAead(debug: Boolean = com.pirlruc.medsilo.BuildConfig.DEBUG) :
    Aead by AesGcmAead(
        KeystoreAesGcmKey.getOrCreate(
            PrefsKeyAlias.current(debug),
            userAuthenticationRequired = false,
            invalidatedByBiometricEnrollment = false,
        ),
    )
