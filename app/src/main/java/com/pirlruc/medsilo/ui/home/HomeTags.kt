package com.pirlruc.medsilo.ui.home

/** Test tags of home's notices. */
object HomeTags {
    const val NAMES_UNREADABLE = "home_names_unreadable"
    const val OPENED_INSTEAD = "home_opened_instead"
    const val CALENDAR_REPORT = "home_calendar_report"

    /** A line of the calendar report that has no tag of its own. */
    const val CALENDAR_REPORT_LINE = "home_calendar_report_line"

    /** The line for events a timed-out delete read but did not finish. */
    const val CALENDAR_NOT_REACHED = "home_calendar_not_reached"

    /** The line for deleted events the calendar had not synced yet. */
    const val CALENDAR_WAITING = "home_calendar_waiting"

    /** The line for events that came back in the calendar after MedSilo deleted them. */
    const val CALENDAR_STILL_THERE = "home_calendar_still_there"

    /** The line for a delete whose time ran out before it read the events. */
    const val CALENDAR_UNCHECKED = "home_calendar_unchecked"
}
