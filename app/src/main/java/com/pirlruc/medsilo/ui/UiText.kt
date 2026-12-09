package com.pirlruc.medsilo.ui

import android.content.res.Resources
import java.util.Locale

/** Resolves a string resource, or the English fallback when tests pass no resources. */
class UiText(private val resources: Resources? = null) {
    fun get(id: Int, english: String): String = resources?.getString(id) ?: english

    fun get(id: Int, english: String, vararg args: Any): String {
        val resolved = resources ?: return String.format(Locale.US, english, *args)
        return resolved.getString(id, *args)
    }
}
