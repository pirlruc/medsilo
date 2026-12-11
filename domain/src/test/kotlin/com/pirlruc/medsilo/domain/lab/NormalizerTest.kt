package com.pirlruc.medsilo.domain.lab

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NormalizerTest {
    @Test
    fun namesFoldDiacriticsCasePunctuationAndWidth() {
        assertEquals("acido urico", NameNormalizer.key("Ácido  Úrico"))
        assertEquals("hemoglobina a1c", NameNormalizer.key("HEMOGLOBINA A1c:"))
        assertEquals("25 oh vitamina d", NameNormalizer.key("25-OH Vitamina D"))
        assertEquals("γ gt", NameNormalizer.key("γ-GT"))
        assertEquals("na", NameNormalizer.key("Na+"))
        assertEquals("ab", NameNormalizer.key("ＡＢ"))
        assertEquals("", NameNormalizer.key("  --  "))
        assertEquals("", NameNormalizer.key(""))
        assertEquals(NameNormalizer.MAX_CHARS, NameNormalizer.key("a".repeat(500)).length)
    }

    @Test
    fun variantsDropParenthesesAndNoise() {
        val keys = NameNormalizer.variants("Hemoglobina (Hb)").map { it.key }
        assertEquals(listOf("hemoglobina hb", "hemoglobina", "hb"), keys)
        val noisy = NameNormalizer.variants("Creatinina soro método Jaffé")
        assertEquals("creatinina soro metodo jaffe", noisy.first().key)
        assertTrue(noisy.last().stripped)
        assertEquals("creatinina", noisy.last().key)
        assertEquals(listOf("a"), NameNormalizer.variants("a").map { it.key })
        assertEquals(listOf("b"), NameNormalizer.variants(")(b").map { it.key })
        assertEquals(emptyList<NameNormalizer.Variant>(), NameNormalizer.variants("()"))
    }

    @Test
    fun noiseWordsAreRemovedOnlyWhereTheyAreNoise() {
        assertEquals("glicose", NameNormalizer.stripNoise("glicose no sangue"))
        assertEquals("no brain", NameNormalizer.stripNoise("no brain"))
        assertEquals("ureia", NameNormalizer.stripNoise("ureia serico enzimatico"))
        assertEquals("", NameNormalizer.stripNoise("soro"))
        assertEquals("ureia", NameNormalizer.stripNoise("ureia metodo enzimatico"))
    }

    @Test
    fun unitFamiliesShareOneKey() {
        val family = listOf("x10^3/µL", "10^3/uL", "x 10³/μL", "X10^3/ µL", "×10^3/µL", "10⋅3/μL", "x10^3/µL")
        assertEquals(setOf("103/ul"), family.map(UnitNormalizer::key).toSet())
        assertEquals("109/l", UnitNormalizer.key("10^9/L"))
        assertEquals("109/l", UnitNormalizer.key("x10^9/L"))
        assertEquals("/mm3", UnitNormalizer.key("/mm³"))
        assertEquals("mg/dl", UnitNormalizer.key("mg/dL"))
        assertEquals("ug/dl", UnitNormalizer.key("µg/dL"))
        assertEquals("x", UnitNormalizer.key("x"))
        assertEquals("xy", UnitNormalizer.key("xy"))
        assertEquals("", UnitNormalizer.key(" ^· "))
        assertEquals(UnitNormalizer.MAX_CHARS, UnitNormalizer.key("a".repeat(100)).length)
    }
}
