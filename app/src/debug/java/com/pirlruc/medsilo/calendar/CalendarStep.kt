package com.pirlruc.medsilo.calendar

import android.content.Context
import java.io.File
import kotlinx.coroutines.delay

/**
 * The points a debug build can pause at, for the device checks that kill or lock the app half way through a calendar write
 * (D5, D6, D10). Each name equals a [CalendarPoints] string. This class and [FileCalendarHook] exist only in the debug
 * build; the release dex does not contain them.
 */
internal enum class CalendarStep {
    AFTER_PENDING,
    AFTER_INSERT,
    AFTER_COMMIT,
    AFTER_UPDATE,
    BEFORE_DELETE,
    AFTER_DELETE,
    CLEANUP_READ,
    CLEANUP_DONE,
    ;

    companion object {
        /** The step called [name], or null for any other text. */
        fun named(name: String): CalendarStep? = entries.firstOrNull { it.name == name }
    }
}

/**
 * Pauses at the step named in [file] for as long as the file holds that name: `run-as <app> sh -c 'echo AFTER_INSERT >
 * files/calendar-step'` arms it, removing the file releases it. A missing file, or another name, never pauses.
 */
internal class FileCalendarHook(private val file: File, private val pollMs: Long = POLL_MS) : CalendarHook {
    override suspend fun at(point: String) {
        while (armedFor(point)) delay(pollMs)
    }

    private fun armedFor(point: String): Boolean = file.isFile && CalendarStep.named(file.readText().trim())?.name == point

    private companion object {
        const val POLL_MS = 100L
    }
}

/** The debug build's hook: it reads `files/calendar-step`. */
internal fun defaultCalendarHook(context: Context): CalendarHook = FileCalendarHook(File(context.filesDir, "calendar-step"))
