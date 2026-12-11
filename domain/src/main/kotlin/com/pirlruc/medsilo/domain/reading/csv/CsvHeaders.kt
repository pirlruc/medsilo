package com.pirlruc.medsilo.domain.reading.csv

import com.pirlruc.medsilo.domain.reading.GlucoseContext
import com.pirlruc.medsilo.domain.reading.GlucoseUnit
import java.text.Normalizer

/** A header cell reduced to its words: lowercase, accents and punctuation gone, unit tokens split off. */
internal class HeaderName(val stem: String, val unit: GlucoseUnit?, val forbidden: Boolean)

/**
 * The alias tables and the text normaliser for headers, units and meal markers. Insulin, carbohydrate, food and ketone
 * columns are recognised only to be refused: [HeaderName.forbidden] columns are never mapped to any role.
 */
internal object CsvAliases {
    val timestamp: Set<String> = setOf("timestamp", "date time", "datetime", "device timestamp", "data e hora", "data hora")
    val date: Set<String> = setOf("date", "data")
    val time: Set<String> = setOf("time", "hora")
    val value: Set<String> =
        setOf("glucose", "blood glucose", "glucose value", "result", "reading", "value", "glicemia", "glicose")
    val unit: Set<String> = setOf("unit", "units", "unidade", "unidades")
    val context: Set<String> = setOf("meal", "meal marker", "context", "tag", "notes", "marcador", "momento")

    private val forbiddenStarts = listOf("insulin", "carb", "hidrat", "food", "ketone", "cetona", "ceto", "comida", "aliment")

    private val meals: Map<String, GlucoseContext> =
        mapOf(
            "fasting" to GlucoseContext.FASTING,
            "em jejum" to GlucoseContext.FASTING,
            "before meal" to GlucoseContext.BEFORE_MEAL,
            "pre meal" to GlucoseContext.BEFORE_MEAL,
            "antes da refeicao" to GlucoseContext.BEFORE_MEAL,
            "after meal" to GlucoseContext.AFTER_MEAL,
            "post meal" to GlucoseContext.AFTER_MEAL,
            "depois da refeicao" to GlucoseContext.AFTER_MEAL,
            "bedtime" to GlucoseContext.BEDTIME,
            "ao deitar" to GlucoseContext.BEDTIME,
        )

    /** Lowercase words of [text] with accents removed; every run of non-alphanumerics is one break. */
    fun words(text: String): List<String> {
        val plain = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD)
        val out = ArrayList<String>()
        val word = StringBuilder()
        for (ch in plain) {
            if (ch in 'a'..'z' || ch in '0'..'9') {
                word.append(ch)
            } else if (Character.getType(ch) != Character.NON_SPACING_MARK.toInt() && word.isNotEmpty()) {
                out += word.toString()
                word.setLength(0)
            }
        }
        if (word.isNotEmpty()) out += word.toString()
        return out
    }

    /** Splits a header cell into [HeaderName]. */
    fun header(raw: String): HeaderName {
        val words = words(raw)
        val rest = ArrayList<String>()
        var unit: GlucoseUnit? = null
        var i = 0
        while (i < words.size) {
            val found = unitAt(words, i)
            if (found == null) {
                rest += words[i]
                i += 1
            } else {
                unit = found.first
                i += found.second
            }
        }
        return HeaderName(rest.joinToString(" "), unit, words.any { w -> forbiddenStarts.any { w.startsWith(it) } })
    }

    /** The unit spelled at [at] (`mg dl`, `mgdl`, `mmol l`, `mmoll`) and how many words it spans. */
    private fun unitAt(words: List<String>, at: Int): Pair<GlucoseUnit, Int>? {
        val w = words[at]
        val next = words.getOrNull(at + 1)
        return when {
            w == "mgdl" -> GlucoseUnit.MG_DL to 1
            w == "mmoll" -> GlucoseUnit.MMOL_L to 1
            w == "mg" && next == "dl" -> GlucoseUnit.MG_DL to 2
            w == "mmol" && next == "l" -> GlucoseUnit.MMOL_L to 2
            else -> null
        }
    }

    /** The unit named by a whole unit cell, or null. */
    fun unitCell(raw: String): GlucoseUnit? {
        val h = header(raw)
        return if (h.stem.isEmpty() && !h.forbidden) h.unit else null
    }

    /** The meal marker a cell spells exactly, else [GlucoseContext.UNSPECIFIED]. The text itself is dropped. */
    fun mealOf(raw: String): GlucoseContext = meals[words(raw).joinToString(" ")] ?: GlucoseContext.UNSPECIFIED
}
