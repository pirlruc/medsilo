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

    /** Every plain string of every resource file of [locale], for wording that spans the screens. */
    private fun everyString(locale: String): Map<String, String> {
        val files = File("src/main/res/$locale").listFiles { file -> file.extension == "xml" }.orEmpty()
        assertTrue(files.size > 1)
        return files.flatMap { file ->
            val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement
            elements(root, "string").map { it.getAttribute("name") to it.textContent.replace("\\'", "'") }
        }.toMap()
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
        assertEquals(
            setOf(
                "cal_note_copies_left",
                "cal_report_removed",
                "cal_report_failed",
                "cal_report_not_ready",
                "cal_report_updates_off",
                "cal_report_waiting",
                "cal_report_still_there",
                "cal_leftover_title",
            ),
            plurals("values").keys,
        )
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
        // Owner decision 3: MedSilo adds no name, whoever the appointment is for.
        assertTrue(en.getValue("cal_share_hint").endsWith("MedSilo never adds a name."))
        assertTrue(pt.getValue("cal_share_hint").endsWith("O MedSilo nunca adiciona um nome."))
        // Owner decision 18: a GONE event is one MedSilo cannot find, not one known to be removed.
        assertEquals(
            "MedSilo can't find this event in your calendar any more. If it is still there, MedSilo no longer manages it.",
            en["cal_gone"],
        )
        // Owner decision 16: an event that came back offers "Open in calendar" and "Try again".
        assertEquals("Open in calendar" to "Abrir no calendário", en["cal_open_event"] to pt["cal_open_event"])
        assertEquals("Try again" to "Tentar novamente", en["cal_try_again"] to pt["cal_try_again"])
        assertEquals("Remove it from your calendar first." to "Remova-o primeiro do seu calendário.", en["cal_note_remove_first"] to pt["cal_note_remove_first"])
        // A hand-off event is out of MedSilo's reach: the line names the event and where to remove it.
        assertEquals(
            "The event stays in your calendar app. Remove it there." to
                "O evento continua na sua aplicação de calendário. Remova-o na aplicação de calendário.",
            en["cal_cancel_handed_off"] to pt["cal_cancel_handed_off"],
        )
    }

    @Test
    fun portugueseCallsTheAppointmentMarcacaoAndOnlyTheEventTitleCompromisso() {
        val title = "Compromisso"
        val pt = everyString("values-pt-rPT")
        // Owner decision 2: the event's default title; quoted as that title, it is the only place the word appears.
        assertEquals(title, pt["event_default_title"])
        assertEquals("Partilhar ficheiro da marcação", pt["export_share_title"])
        val others = pt.filterKeys { it != "event_default_title" }.mapValues { it.value.replace("“$title”", "") }
        assertEquals(emptyMap<String, String>(), others.filterValues { it.contains("compromisso", ignoreCase = true) })
    }

    @Test
    fun theBannedListsCatchWhatTheyShould() {
        val probe = mapOf("a" to "You should go", "b" to "It is urgent", "c" to "Don't forget it", "d" to "It is safe")
        assertEquals(4, hits(probe, english).map { it.substringBefore(':') }.toSet().size)
        val pt = mapOf("a" to "Deve ir", "b" to "É urgente", "c" to "Não se esqueça", "d" to "É seguro")
        assertEquals(4, hits(pt, portuguese).map { it.substringBefore(':') }.toSet().size)
    }
}
