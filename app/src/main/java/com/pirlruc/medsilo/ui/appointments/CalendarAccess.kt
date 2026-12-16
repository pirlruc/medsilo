package com.pirlruc.medsilo.ui.appointments

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.net.toUri

/**
 * The production [CalendarAccessPort]. The refusal count sits in a plain, non-secret preferences file: one number about
 * the app, never about a person.
 */
internal class SystemCalendarAccess(private val context: Context, override val sdk: Int = Build.VERSION.SDK_INT) : CalendarAccessPort {
    private val prefs by lazy { context.getSharedPreferences(FILE, Context.MODE_PRIVATE) }

    override fun granted(): Boolean = CalendarPermissions.NAMES.all {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }

    override fun denials(): Int = prefs.getInt(DENIALS, 0)

    override fun markDenied() {
        prefs.edit { putInt(DENIALS, denials() + 1) }
    }

    private companion object {
        const val FILE = "medsilo_calendar_ui"
        const val DENIALS = "calendar_denials"
    }
}

/** The calendar permissions, asked together in one dialog, and what the settings screen does with them. */
internal object CalendarPermissions {
    val NAMES: Array<String> = arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)

    /** This app's page in the system settings, where a refused permission is allowed or a granted one removed. */
    fun appSettings(context: Context): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri())

    /**
     * Gives both permissions back when the app process ends (API 33 and later). It is app-wide: calendar updates stop for
     * every person. Below API 33 there is no such call; the screen offers [appSettings] instead.
     */
    fun revoke(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) context.revokeSelfPermissionsOnKill(NAMES.toList())
    }
}
