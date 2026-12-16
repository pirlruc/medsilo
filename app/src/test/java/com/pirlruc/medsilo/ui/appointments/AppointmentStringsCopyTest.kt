package com.pirlruc.medsilo.ui.appointments

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * Copy rules for the appointment screens: they show what the person entered and never advise. No "should",
 * "recommend", "remember to" or "don't forget", no safety or urgency wording, in either locale. No string takes a
 * person's name: every placeholder is a date, a time, a duration or a zone, so the only arguments are those.
 */
class AppointmentStringsCopyTest {
    private val english = listOf(
        "\\bshould\\b", "\\brecommend\\w*", "\\badvi[cs]e\\w*", "\\bremember to\\b", "\\bdon't forget\\b", "\\bmust\\b",
        "\\bsafe\\w*", "\\bdanger\\w*", "\\burgent\\w*", "\\bmissed\\b", "\\boverdue\\b", "\\blate\\b",
    )
    private val portuguese = listOf(
        "\\bdev(e|em|eria|eriam|erá)\\b", "\\brecomend\\w*", "\\baconselh\\w*", "\\blembre-se\\b", "\\bnão se esqueça\\b",
        "\\bsegur\\w*", "\\bperig\\w*", "\\burgent\\w*", "\\besquecid\\w*", "\\bem atraso\\b", "\\batras\\w*",
    )

    /** The strings that take an argument, and what each argument is. */
    private val placeholders = mapOf(
        "appt_time_range" to 2,
        "appt_date_time" to 2,
        "appt_duration_value" to 1,
        "appt_zone_label" to 1,
        "appt_field_zone" to 1,
        "appt_note_gap" to 2,
        "appt_note_overlap" to 1,
    )

    /** The strings of [locale] as Android shows them: an escaped apostrophe is an apostrophe. */
    private fun strings(locale: String): Map<String, String> {
        val file = File("src/main/res/$locale/appointment_strings.xml")
        assertTrue("$file exists", file.isFile)
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement
        val nodes = root.getElementsByTagName("string")
        return (0 until nodes.length).map { nodes.item(it) as Element }.associate { it.getAttribute("name") to it.textContent.replace("\\'", "'") }
    }

    private fun hits(texts: Map<String, String>, banned: List<String>): List<String> = texts.flatMap { (name, text) ->
        banned.filter { Regex(it, RegexOption.IGNORE_CASE).containsMatchIn(text) }.map { "$name: $it" }
    }

    private fun arguments(text: String): Int = Regex("%\\d\\$[sd]").findAll(text).count()

    @Test
    fun englishCopyAvoidsAdviceWords() {
        val texts = strings("values")
        assertTrue(texts.size > 60)
        assertEquals(emptyList<String>(), hits(texts, english))
    }

    @Test
    fun portugueseCopyAvoidsAdviceWordsInBothLanguages() {
        assertEquals(emptyList<String>(), hits(strings("values-pt-rPT"), portuguese + english))
    }

    @Test
    fun bothLocalesHaveTheSameStringsAndPlaceholders() {
        val en = strings("values")
        val pt = strings("values-pt-rPT")
        assertEquals(en.keys, pt.keys)
        val withArgs = en.filterValues { arguments(it) > 0 }.mapValues { arguments(it.value) }
        assertEquals(placeholders, withArgs)
        assertEquals(placeholders, pt.filterValues { arguments(it) > 0 }.mapValues { arguments(it.value) })
    }

    @Test
    fun theKeyWordingIsExact() {
        val en = strings("values")
        val pt = strings("values-pt-rPT")
        assertEquals("Record this visit" to "Registar esta consulta", en["appt_visit_record"] to pt["appt_visit_record"])
        assertEquals("Not in a calendar" to "Não está num calendário", en["appt_calendar_none"] to pt["appt_calendar_none"])
        assertEquals(
            "Saved. It could not be linked to the appointment." to "Guardado. Não foi possível ligá-lo à marcação.",
            en["record_visit_unlinked"] to pt["record_visit_unlinked"],
        )
        assertEquals("Use this phone's time zone", en["appt_use_device_zone"])
    }

    @Test
    fun theBannedListsCatchWhatTheyShould() {
        val probe = mapOf("a" to "You should go", "b" to "We recommend it", "c" to "Remember to bring", "d" to "It is safe")
        assertEquals(4, hits(probe, english).map { it.substringBefore(':') }.toSet().size)
        val pt = mapOf("a" to "Deve ir", "b" to "Recomendamos", "c" to "Lembre-se de levar", "d" to "É seguro")
        assertEquals(4, hits(pt, portuguese).map { it.substringBefore(':') }.toSet().size)
    }
}
