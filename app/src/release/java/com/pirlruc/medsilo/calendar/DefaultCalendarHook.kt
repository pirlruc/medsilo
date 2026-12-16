package com.pirlruc.medsilo.calendar

import android.content.Context

/** The release build has no hook: no point can be paused, and no debug class is in the app. */
internal fun defaultCalendarHook(context: Context): CalendarHook = CalendarHook.NONE
