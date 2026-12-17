package com.pirlruc.medsilo.domain.medication

import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Copy rules for the medication domain: no dosing advice, never the words "missed" or "overdue", and no "limit" or
 * "maximum" (an as-needed dose has none).
 */
class MedicationCopyTest {
    private val banned = listOf(
        "missed", "overdue", "late", "should", "recommended", "safe", "dangerous", "interaction", "effective",
        "maximum", "limit",
    )

    @Test
    fun domainSourcesAndNamesAvoidBannedWords() {
        val roots = listOf("medication", "reminder").map { File("src/main/kotlin/com/pirlruc/medsilo/domain/$it") }
        val files = roots.flatMap { it.walkTopDown().filter { f -> f.extension == "kt" }.toList() }
        assertTrue(files.size >= 10)
        val hits = files.flatMap { file ->
            val words = Regex("[A-Za-z]+").findAll(file.readText().replace(Regex("([a-z])([A-Z])"), "$1 $2")).map { it.value.lowercase() }
            words.filter { it in banned }.map { "${file.name}: $it" }.toList()
        }
        assertEquals(emptyList<String>(), hits)
    }

    @Test
    fun enumNamesAvoidBannedWords() {
        val names = (
            MedicationIssue.entries.map { it.name } + DoseOutcome.entries.map { it.name } + StockEventKind.entries.map { it.name }
            ).flatMap { it.lowercase().split('_') }
        assertEquals(emptyList<String>(), names.filter { it in banned })
    }
}
