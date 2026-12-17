package com.pirlruc.medsilo.ui.medication

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * Copy rules for the medication screens (D8, mirrors `:domain` `MedicationCopyTest`): informational text only. No
 * "missed", "overdue" or "late", no "should" or "recommended", no safety, interaction or effectiveness wording, and no
 * dosing advice, in either locale. As-needed doses have no limit, maximum, interval or "too soon" (MS-072-T1). No string
 * takes a medicine name.
 */
class MedicationStringsCopyTest {
    private val english = listOf(
        "\\bmissed\\b", "\\boverdue\\b", "\\blate\\b", "\\blateness\\b", "\\bshould\\b", "\\brecommend\\w*", "\\bsafe\\w*",
        "\\bunsafe\\b", "\\bdanger\\w*", "\\binteract\\w*", "\\beffective\\w*", "\\bdos(e|ing) advice\\b", "\\badvised?\\b",
        "\\bmax\\w*", "\\blimit\\w*", "\\btoo (soon|many|much)\\b",
    )
    private val portuguese = listOf(
        "\\besquecid\\w*", "\\bem atraso\\b", "\\batras\\w*", "\\bdev(e|em|eria|eriam|erá)\\b", "\\brecomend\\w*",
        "\\bsegur\\w*", "\\bperig\\w*", "\\binteraç\\w*", "\\beficaz\\w*", "\\beficácia\\b", "\\bconselho de dose\\b",
        "\\baconselh(a|amos|ado|ável)\\b",
        "\\bmáxim\\w*", "\\blimite\\w*", "\\bdemasiad\\w*", "\\bintervalo\\b",
    )

    private fun strings(locale: String): Map<String, String> {
        val file = File("src/main/res/$locale/medication_strings.xml")
        assertTrue("$file exists", file.isFile)
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val root = document.documentElement
        val texts = mutableMapOf<String, String>()
        val singles = root.getElementsByTagName("string")
        for (i in 0 until singles.length) {
            val node = singles.item(i) as Element
            texts[node.getAttribute("name")] = node.textContent
        }
        val plurals = root.getElementsByTagName("plurals")
        for (i in 0 until plurals.length) {
            val node = plurals.item(i) as Element
            val items = node.getElementsByTagName("item")
            for (j in 0 until items.length) texts["${node.getAttribute("name")}#$j"] = items.item(j).textContent
        }
        return texts
    }

    private fun hits(texts: Map<String, String>, banned: List<String>): List<String> = texts.flatMap { (name, text) ->
        banned.filter { Regex(it, RegexOption.IGNORE_CASE).containsMatchIn(text) }.map { "$name: $it" }
    }

    @Test
    fun englishCopyAvoidsBannedWords() {
        val texts = strings("values")
        assertTrue(texts.size > 80)
        assertEquals(emptyList<String>(), hits(texts, english))
    }

    @Test
    fun portugueseCopyAvoidsBannedWordsInBothLanguages() {
        val texts = strings("values-pt-rPT")
        assertEquals(emptyList<String>(), hits(texts, portuguese + english))
    }

    @Test
    fun bothLocalesHaveTheSameStrings() {
        val en = strings("values").keys.map { it.substringBefore('#') }.toSet()
        val pt = strings("values-pt-rPT").keys.map { it.substringBefore('#') }.toSet()
        assertEquals(en, pt)
    }

    @Test
    fun theNeutralStatusWordsAndThePrnLineAreExact() {
        val texts = strings("values")
        assertEquals("Taken", texts["med_status_taken"])
        assertEquals("Skipped", texts["med_status_skipped"])
        assertEquals("Not logged", texts["med_status_not_logged"])
        assertEquals("No estimate for as-needed medicines", texts["med_estimate_as_needed"])
        assertEquals("Estimate from the stock you entered and your schedule. It is not medical advice.", texts["med_estimate_disclaimer"])
    }

    @Test
    fun theReminderSettingsNotesAreExact() {
        val texts = strings("values")
        assertEquals("Reminders can arrive up to about an hour after the set time.", texts["rem_exact_off_note"])
        assertEquals("Reminders are off: alarms stay set but nothing is shown.", texts["rem_notifications_off_note"])
        assertEquals("After a restart, reminders resume once the phone is unlocked.", texts["rem_restart_note"])
    }

    @Test
    fun theBannedListCatchesWhatItShould() {
        val probe = mapOf("a" to "You missed a dose", "b" to "Overdue", "c" to "Doses run late", "d" to "You should take it", "e" to "No dosing advice")
        assertEquals(5, hits(probe, english).map { it.substringBefore(':') }.toSet().size)
        val pt = mapOf("a" to "Toma esquecida", "b" to "Em atraso", "c" to "Deve tomar", "d" to "É seguro", "e" to "Interação")
        assertEquals(5, hits(pt, portuguese).map { it.substringBefore(':') }.toSet().size)
    }

    @Test
    fun theAsNeededBansCatchWhatTheyShould() {
        val probe = mapOf("a" to "Maximum reached", "b" to "Daily limit", "c" to "Too soon to take", "d" to "Too many today", "e" to "No max")
        assertEquals(5, hits(probe, english).map { it.substringBefore(':') }.toSet().size)
        val pt = mapOf("a" to "Dose máxima", "b" to "Limite diário", "c" to "Demasiado cedo", "d" to "Demasiadas tomas", "e" to "Intervalo mínimo")
        assertEquals(5, hits(pt, portuguese).map { it.substringBefore(':') }.toSet().size)
    }

    @Test
    fun theAsNeededCopyIsPresentInBothLocales() {
        val en = strings("values")
        val pt = strings("values-pt-rPT")
        listOf("med_prn_log", "med_prn_hint", "med_prn_none_today", "med_prn_remove_title", "med_history_as_needed").forEach {
            assertTrue("$it in en", !en[it].isNullOrBlank())
            assertTrue("$it in pt", !pt[it].isNullOrBlank())
        }
        assertEquals("Log a dose", en["med_prn_log"])
        assertEquals("Registar uma toma", pt["med_prn_log"])
    }
}
