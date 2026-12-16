package com.pirlruc.medsilo.ui.appointments

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * Copy rules for the calendar screens (MS-050-T2b): plain statements, no advice, safety or urgency wording in either
 * locale, the same keys and quantities in both, and no argument but a date or a count, so no string can take a name.
 */
class CalendarStringsCopyTest {
    private val english = listOf(
        "\\bshould\\b", "\\brecommend\\w*", "\\badvi[cs]e\\w*", "\\bremember to\\b", "\\bdon't forget\\b", "\\bmust\\b",
        "\\bsafe\\w*", "\\bdanger\\w*", "\\burgent\\w*", "\\bmissed\\b", "\\boverdue\\b", "\\blate\\b",
    )
    private val portuguese = listOf(
        "\\bdev(e|em|eria|eriam|erá)\\b", "\\brecomend\\w*", "\\baconselh\\w*", "\\blembre-se\\b", "\\bnão se esqueça\\b",
        "\\bsegur\\w*", "\\bperig\\w*", "\\burgent\\w*", "\\besquecid\\w*", "\\bem atraso\\b", "\\batras\\w*",
    )

    /** The strings that take an argument: a date each. */
    private val placeholders = mapOf("cal_opened" to "%1\$s", "cal_record_from" to "%1\$s")

    private fun root(locale: String): Element {
        val file = File("src/main/res/$locale/calendar_strings.xml")
        assertTrue("$file exists", file.isFile)
        return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement
    }

    private fun elements(root: Element, tag: String): List<Element> {
        val nodes = root.getElementsByTagName(tag)
        return (0 until nodes.length).map { nodes.item(it) as Element }
    }

    /** Every string and plural item of [locale] as Android shows it: an escaped apostrophe is an apostrophe. */
    private fun strings(locale: String): Map<String, String> {
        val root = root(locale)
        val plain = elements(root, "string").associate { it.getAttribute("name") to it.textContent }
        val plurals = elements(root, "plurals").flatMap { plural ->
            elements(plural, "item").map { "${plural.getAttribute("name")}.${it.getAttribute("quantity")}" to it.textContent }
        }
        return (plain + plurals).mapValues { it.value.replace("\\'", "'") }
    }

    private fun plurals(locale: String): Map<String, Set<String>> = elements(root(locale), "plurals").associate { plural ->
        plural.getAttribute("name") to elements(plural, "item").map { it.getAttribute("quantity") }.toSet()
    }

    private fun hits(texts: Map<String, String>, banned: List<String>): List<String> = texts.flatMap { (name, text) ->
        banned.filter { Regex(it, RegexOption.IGNORE_CASE).containsMatchIn(text) }.map { "$name: $it" }
    }

    private fun arguments(texts: Map<String, String>): Map<String, String> = texts.filterKeys { '.' !in it }
        .mapValues { Regex("%\\d\\$[sd]").findAll(it.value).joinToString { match -> match.value } }
        .filterValues { it.isNotEmpty() }

    @Test
    fun englishCopyAvoidsAdviceWords() {
        val texts = strings("values")
        assertTrue(texts.size > 70)
        assertEquals(emptyList<String>(), hits(texts, english))
    }

    @Test
    fun portugueseCopyAvoidsAdviceWordsInBothLanguages() {
        assertEquals(emptyList<String>(), hits(strings("values-pt-rPT"), portuguese + english))
    }

    @Test
    fun bothLocalesHaveTheSameStringsPluralsAndPlaceholders() {
        val en = strings("values")
        val pt = strings("values-pt-rPT")
        assertEquals(en.keys.filter { '.' !in it }.toSet(), pt.keys.filter { '.' !in it }.toSet())
        assertEquals(placeholders, arguments(en))
        assertEquals(placeholders, arguments(pt))
        assertEquals(setOf("cal_note_copies_left", "cal_report_removed", "cal_report_failed", "cal_report_not_ready", "cal_report_updates_off"), plurals("values").keys)
        assertTrue(plurals("values").values.all { it == setOf("one", "other") })
        assertEquals(plurals("values").keys, plurals("values-pt-rPT").keys)
        assertTrue(plurals("values-pt-rPT").values.all { it == setOf("one", "many", "other") })
        en.filterKeys { '.' in it }.forEach { (name, text) -> assertTrue(name, "%d" in text) }
        pt.filterKeys { '.' in it }.forEach { (name, text) -> assertTrue(name, "%d" in text) }
    }

    @Test
    fun theKeyWordingIsExact() {
        val en = strings("values")
        val pt = strings("values-pt-rPT")
        assertEquals("Delete anyway" to "Apagar mesmo assim", en["cal_delete_anyway"] to pt["cal_delete_anyway"])
        assertEquals("From the appointment of %1\$s" to "Da marcação de %1\$s", en["cal_record_from"] to pt["cal_record_from"])
        // Owner decision 13: direct-mode events carry MedSilo's package name, and the switch says so.
        assertTrue(en.getValue("cal_settings_switch_hint").contains("Android notes on each event that MedSilo created it"))
        assertTrue(pt.getValue("cal_settings_switch_hint").contains("O Android regista em cada evento que foi o MedSilo a criá-lo"))
        // Revoking the permission is app-wide, and the dialog says so.
        assertTrue(en.getValue("cal_settings_off_revoke_body").contains("everyone in MedSilo"))
        assertTrue(pt.getValue("cal_settings_off_revoke_body").contains("todas as pessoas no MedSilo"))
        assertEquals("On this phone only (not synced)", en["cal_settings_local"])
    }

    @Test
    fun theBannedListsCatchWhatTheyShould() {
        val probe = mapOf("a" to "You should go", "b" to "It is urgent", "c" to "Don't forget it", "d" to "It is safe")
        assertEquals(4, hits(probe, english).map { it.substringBefore(':') }.toSet().size)
        val pt = mapOf("a" to "Deve ir", "b" to "É urgente", "c" to "Não se esqueça", "d" to "É seguro")
        assertEquals(4, hits(pt, portuguese).map { it.substringBefore(':') }.toSet().size)
    }
}
