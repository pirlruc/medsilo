package com.pirlruc.medsilo.calendar

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** C-rule guard: nothing under the calendar sources may write to a log, because a log line could carry appointment text. */
class CalendarLogHygieneTest {
    private val roots = listOf("src/main/java/com/pirlruc/medsilo/calendar", "src/debug/java/com/pirlruc/medsilo/calendar", "src/release/java/com/pirlruc/medsilo/calendar")
    private val forbidden = Regex("""\b(Log\.[a-z]\(|println\(|print\(|Timber\.|printStackTrace|System\.(out|err))""")

    @Test
    fun noCalendarSourceLogsAnything() {
        val files = roots.map(::File).filter { it.isDirectory }.flatMap { dir -> dir.walkTopDown().filter { it.extension == "kt" }.toList() }
        assertTrue(files.size >= 10)
        val hits = files.flatMap { file -> file.readLines().withIndex().filter { forbidden.containsMatchIn(it.value) }.map { "${file.name}:${it.index + 1}" } }
        assertEquals(emptyList<String>(), hits)
    }
}
