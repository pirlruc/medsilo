package com.pirlruc.medsilo.calendar

/**
 * A point inside the writer and the person cleanup where a debug build may pause, to prove every half-way state is safe.
 * The release build has no such hook: [CalendarHook.NONE] does nothing. The points are strings so that the debug-only
 * `CalendarStep` can list them without the release build carrying that class.
 */
internal fun interface CalendarHook {
    /** Called at [point]; a debug hook may suspend here. */
    suspend fun at(point: String)

    companion object {
        /** The hook of a release build and of most tests. */
        val NONE: CalendarHook = CalendarHook { }
    }
}

/** The names of the points the writer and the cleanup call [CalendarHook.at] with. */
internal object CalendarPoints {
    /** The pending link is committed; the provider has not been called. */
    const val AFTER_PENDING: String = "AFTER_PENDING"

    /** The provider inserted the event; the commit has not run. */
    const val AFTER_INSERT: String = "AFTER_INSERT"

    /** The link is `LINKED`. */
    const val AFTER_COMMIT: String = "AFTER_COMMIT"

    /** The provider updated the event; the read-back has not been stored. */
    const val AFTER_UPDATE: String = "AFTER_UPDATE"

    /** A removal is recorded as pending; the provider has not been called. */
    const val BEFORE_DELETE: String = "BEFORE_DELETE"

    /** The provider has deleted; the probe that looks for the event, soft-deleted rows included, has not run. */
    const val AFTER_DELETE: String = "AFTER_DELETE"

    /** The cleanup has read the links and zeroed the key; no provider call has run. */
    const val CLEANUP_READ: String = "CLEANUP_READ"

    /** The cleanup has finished its provider calls; `deletePerson` has not run. */
    const val CLEANUP_DONE: String = "CLEANUP_DONE"

    /** Every point, in the order they occur. */
    val ALL: List<String> = listOf(
        AFTER_PENDING,
        AFTER_INSERT,
        AFTER_COMMIT,
        AFTER_UPDATE,
        BEFORE_DELETE,
        AFTER_DELETE,
        CLEANUP_READ,
        CLEANUP_DONE,
    )
}
