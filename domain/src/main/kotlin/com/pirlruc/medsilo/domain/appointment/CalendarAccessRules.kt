package com.pirlruc.medsilo.domain.appointment

/** Why MedSilo makes no provider call for a person right now. [OPEN] means it may. */
enum class DirectGate {
    /** Calendar updates are on, the permission is granted, a calendar is chosen and it is the one that was chosen. */
    OPEN,

    /** This person's "Keep calendar events up to date" is off. Hand-off is still available. */
    DIRECT_OFF,

    /** The setting is on but Android's calendar permission is off. */
    ACCESS_OFF,

    /** The phone has no calendar storage. */
    NO_PROVIDER,

    /** The setting is on and no calendar is chosen. */
    NO_CALENDAR,

    /** The chosen calendar is gone or is no longer the same one (its fingerprint changed): choose again. */
    CALENDAR_CHANGED,
}

/** Whether the app may ask for the calendar permission. */
enum class PermissionAsk {
    /** Already granted. */
    ON,

    /** The system dialog can be shown. */
    ASK,

    /** Denied twice: only the system settings can grant it now. */
    BLOCKED,
}

/** Pure rules for when MedSilo may touch the calendar provider. */
object CalendarAccessRules {
    /** After this many denials the system stops showing the dialog. */
    const val DENIALS_BEFORE_BLOCKED: Int = 2

    /**
     * The first reason that stops provider calls, in a fixed order, or [DirectGate.OPEN]. [providerAvailable] and
     * [fingerprintMatches] reach the provider, so they run only when everything before them holds: a person whose setting
     * is off, or whose permission is off, causes no provider call at all.
     */
    fun gate(
        directEnabled: Boolean,
        permissionGranted: Boolean,
        calendarChosen: Boolean,
        providerAvailable: () -> Boolean,
        fingerprintMatches: () -> Boolean,
    ): DirectGate = when {
        !directEnabled -> DirectGate.DIRECT_OFF
        !permissionGranted -> DirectGate.ACCESS_OFF
        !providerAvailable() -> DirectGate.NO_PROVIDER
        !calendarChosen -> DirectGate.NO_CALENDAR
        !fingerprintMatches() -> DirectGate.CALENDAR_CHANGED
        else -> DirectGate.OPEN
    }

    /** What the permission row offers, from the system's answer and how often the person said no. */
    fun ask(granted: Boolean, denials: Int): PermissionAsk = when {
        granted -> PermissionAsk.ON
        denials >= DENIALS_BEFORE_BLOCKED -> PermissionAsk.BLOCKED
        else -> PermissionAsk.ASK
    }
}
