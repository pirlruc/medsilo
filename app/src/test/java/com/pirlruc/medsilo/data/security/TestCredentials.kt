package com.pirlruc.medsilo.data.security

import android.content.Context
import android.content.SharedPreferences
import com.pirlruc.medsilo.domain.lock.AesGcmAead
import javax.crypto.KeyGenerator

/** Credentials preferences for tests: the production shape (sealed values, rolling-back durable editor) over a throwaway key. */
internal object TestCredentials {
    fun prefs(context: Context, name: String): SharedPreferences =
        SecurePreferences.open(context, name, AesGcmAead(KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()))
}
