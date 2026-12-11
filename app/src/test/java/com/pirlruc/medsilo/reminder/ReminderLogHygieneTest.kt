package com.pirlruc.medsilo.reminder

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * APP-LOG-001 for the reminder engine: the only log line the package may emit names an exception class, never an
 * alias, person id, slot, label or time. A source scan, because a log call is the one place a value can leak unseen.
 */
class ReminderLogHygieneTest {
    private val sources = File("src/main/java/com/pirlruc/medsilo/reminder").listFiles { f -> f.extension == "kt" }.orEmpty().toList()

    @Test
    fun theOnlyLogCallNamesAnExceptionClass() {
        assertTrue(sources.size >= 8)
        val calls = sources.flatMap { file -> file.readLines().filter { Regex("""\b(Log|Timber)\.|println|printStackTrace|Logger""").containsMatchIn(it) }.map { file.name to it.trim() } }
        assertEquals(
            listOf("ReminderServices.kt" to """Log.w(TAG, "reminder step failed: ${'$'}{error.javaClass.simpleName}")"""),
            calls,
        )
    }

    @Test
    fun noReminderSourceLogsThroughOtherChannels() {
        val banned = Regex("""\bSystem\.(out|err)\b|\.logcat""")
        sources.forEach { file -> assertTrue(file.name, file.readLines().none { banned.containsMatchIn(it) }) }
    }
}
