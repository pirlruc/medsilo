package com.pirlruc.medsilo.domain.reading.csv

import com.pirlruc.medsilo.domain.reading.GlucoseContext
import com.pirlruc.medsilo.domain.reading.GlucoseUnit
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CsvAliasesTest {
    @Test
    fun splitsUnitTokensOffHeaders() {
        val mg = CsvAliases.header("Glucose (mg/dL)")
        assertEquals("glucose", mg.stem)
        assertEquals(GlucoseUnit.MG_DL, mg.unit)
        assertEquals(GlucoseUnit.MMOL_L, CsvAliases.header("Historic Glucose mmol/L").unit)
        assertEquals("historic glucose", CsvAliases.header("Historic Glucose mmol/L").stem)
        assertEquals(GlucoseUnit.MG_DL, CsvAliases.header("Glicemia mgdl").unit)
        assertNull(CsvAliases.header("Glicose").unit)
        assertEquals("data e hora", CsvAliases.header("Data e Hora").stem)
        assertEquals("glicose", CsvAliases.header("  GLICOSE  ").stem)
        assertEquals("momento", CsvAliases.header("Mómento").stem)
    }

    @Test
    fun refusesDosingFoodAndKetoneColumns() {
        for (name in listOf("Rapid-Acting Insulin (units)", "Insulina rápida", "Carbohydrates (grams)", "Hidratos de carbono", "Non-numeric Food", "Ketone mmol/L", "Cetonas", "Glucose Insulin")) {
            assertTrue(CsvAliases.header(name).forbidden, name)
        }
        assertFalse(CsvAliases.header("Glucose").forbidden)
    }

    @Test
    fun readsUnitAndMealCells() {
        assertEquals(GlucoseUnit.MMOL_L, CsvAliases.unitCell("mmol/L"))
        assertEquals(GlucoseUnit.MG_DL, CsvAliases.unitCell(" MG/DL "))
        assertNull(CsvAliases.unitCell("g/dL"))
        assertEquals(GlucoseUnit.MMOL_L, CsvAliases.unitCell("mmol l"))
        assertEquals(GlucoseUnit.MMOL_L, CsvAliases.unitCell("mmoll"))
        assertNull(CsvAliases.unitCell("insulin mg/dL"))
        assertNull(CsvAliases.unitCell("glucose mg/dL"))
        assertEquals(GlucoseContext.FASTING, CsvAliases.mealOf("Em jejum"))
        assertEquals(GlucoseContext.BEFORE_MEAL, CsvAliases.mealOf("Antes da refeição"))
        assertEquals(GlucoseContext.AFTER_MEAL, CsvAliases.mealOf("post-meal"))
        assertEquals(GlucoseContext.BEDTIME, CsvAliases.mealOf("Ao deitar"))
        assertEquals(GlucoseContext.UNSPECIFIED, CsvAliases.mealOf("fasting but felt dizzy"))
        assertEquals(GlucoseContext.UNSPECIFIED, CsvAliases.mealOf(""))
    }
}
