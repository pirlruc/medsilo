package com.pirlruc.medsilo.domain.lab

import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll
import java.math.BigDecimal
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AnalyteCatalogueTest {
    private val catalogue = AnalyteCatalogue.default

    private fun conv(
        id: String,
        unit: String,
    ): Pair<Analyte, UnitDef> {
        val analyte = checkNotNull(catalogue.byId(id))
        return analyte to checkNotNull(catalogue.unitOf(analyte, unit))
    }

    private fun toCanonical(
        id: String,
        unit: String,
        value: String,
    ): BigDecimal {
        val (analyte, def) = conv(id, unit)
        return catalogue.canonical(analyte, def, BigDecimal(value))
    }

    private fun fromCanonical(
        id: String,
        unit: String,
        value: String,
        scale: Int? = null,
    ): BigDecimal {
        val (analyte, def) = conv(id, unit)
        return if (scale == null) catalogue.fromCanonical(analyte, def, BigDecimal(value)) else catalogue.fromCanonical(analyte, def, BigDecimal(value), scale)
    }

    @Test
    fun releasedIdsAreNeverRemovedOrRenamed() {
        // Release 0.3.0. Append only; a removed analyte must stay in CatalogueData.kt.
        val released =
            listOf(
                "albumin", "albumin_creatinine_ratio", "alp", "alt", "anti_tpo", "ast", "basophils_abs", "basophils_pct",
                "bilirubin_direct", "bilirubin_total", "calcium", "chloride", "cholesterol_hdl", "cholesterol_ldl",
                "cholesterol_non_hdl", "cholesterol_total", "cholesterol_vldl", "creatinine", "crp", "egfr", "eosinophils_abs",
                "eosinophils_pct", "esr", "ferritin", "folate", "ft3", "ft4", "ggt", "glucose", "hba1c", "hematocrit",
                "hemoglobin", "inr", "iron", "ldh", "lymphocytes_abs", "lymphocytes_pct", "magnesium", "mch", "mchc", "mcv",
                "monocytes_abs", "monocytes_pct", "mpv", "neutrophils_abs", "neutrophils_pct", "phosphorus", "platelets",
                "potassium", "protein_total", "psa_total", "rbc", "rdw", "sodium", "transferrin", "transferrin_saturation",
                "triglycerides", "tsh", "urea", "uric_acid", "urine_albumin", "urine_creatinine", "urine_density",
                "urine_erythrocytes", "urine_leukocytes", "urine_ph", "vitamin_b12", "vitamin_d_25oh", "wbc",
            )
        val now = catalogue.analytes.map { it.id }.toSet()
        assertEquals(emptySet<String>(), released.toSet() - now)
        assertEquals(emptySet<String>(), now - released.toSet())
    }

    @Test
    fun sharedNamesAreOnlyAllowedAcrossGroupsOrWhenUnitsTellThemApart() {
        val byKey = HashMap<String, MutableList<Analyte>>()
        for (a in catalogue.analytes) {
            (listOf(a.namePt, a.nameEn) + a.aliases).map(NameNormalizer::key).distinct().forEach { byKey.getOrPut(it) { mutableListOf() }.add(a) }
        }
        for ((key, owners) in byKey.filterValues { it.size > 1 }) {
            for (x in owners) {
                for (y in owners.filter { it !== x }) {
                    val unitsX = x.units.flatMap { u -> (listOf(u.symbol) + u.aliases).map(UnitNormalizer::key) }.toSet()
                    val unitsY = y.units.flatMap { u -> (listOf(u.symbol) + u.aliases).map(UnitNormalizer::key) }.toSet()
                    assertTrue(x.group != y.group || unitsX.intersect(unitsY).isEmpty(), "$key shared by ${x.id} and ${y.id}")
                }
            }
        }
    }

    @Test
    fun everyNameResolvesToItsOwnAnalyteOrAnAmbiguityThatContainsIt() {
        for (a in catalogue.analytes) {
            for (name in listOf(a.namePt, a.nameEn) + a.aliases) {
                val found = catalogue.match(name)
                val ids = if (found is MatchResult.Exact) listOf(found.analyte.id) else (found as MatchResult.Ambiguous).candidates.map { it.id }
                assertTrue(a.id in ids, "$name -> $ids")
            }
        }
    }

    @Test
    fun exactNamesDoNotCollapseNeighbours() {
        fun id(name: String) = (catalogue.match(name) as MatchResult.Exact).analyte.id
        assertEquals("cholesterol_total", id("Colesterol total"))
        assertEquals("cholesterol_hdl", id("Colesterol HDL"))
        assertEquals("cholesterol_ldl", id("Colesterol LDL"))
        assertEquals("hba1c", id("Hemoglobina A1c"))
        assertEquals("hemoglobin", id("Hemoglobina"))
        assertEquals("ast", id("TGO"))
        assertEquals("glucose", id("Glicose (soro)"))
        assertEquals("creatinine", id("Creatinina sérica método Jaffé"))
        assertEquals("urea", id("Ureia no sangue"))
        assertEquals("sodium", id("Na+"))
        assertEquals(MatchResult.None, catalogue.match("Colesterl HDL"))
        assertEquals(MatchResult.None, catalogue.match(""))
    }

    @Test
    fun sectionPicksBetweenBloodAndUrineAndIsOtherwiseAmbiguous() {
        assertEquals("wbc", (catalogue.match("Leucócitos", AnalyteGroup.HEMATOLOGY) as MatchResult.Exact).analyte.id)
        assertEquals("urine_leukocytes", (catalogue.match("Leucócitos", AnalyteGroup.URINE) as MatchResult.Exact).analyte.id)
        val open = catalogue.match("Leucócitos", AnalyteGroup.OTHER) as MatchResult.Ambiguous
        assertEquals(setOf("wbc", "urine_leukocytes"), open.candidates.map { it.id }.toSet())
        assertTrue(catalogue.match("Leucócitos") is MatchResult.Ambiguous)
        assertFalse((catalogue.match("Glicose (soro)") as MatchResult.Exact).viaVariant)
        assertTrue((catalogue.match("Glicose soro") as MatchResult.Exact).viaVariant)
    }

    @Test
    fun prefixMatchTakesTheLongestName() {
        val tokens = "Hemoglobina A1c 5,7 %".split(' ')
        val hit = checkNotNull(catalogue.matchPrefix(tokens))
        assertEquals(2, hit.length)
        assertEquals("hba1c", hit.candidates.single().id)
        assertEquals(1, checkNotNull(catalogue.matchPrefix(listOf("Hemoglobina", "13,5"))).length)
        assertNull(catalogue.matchPrefix(listOf("Nada", "5")))
        assertNull(catalogue.matchPrefix(emptyList()))
        assertEquals(2, checkNotNull(catalogue.matchPrefix(listOf("Leucócitos", "5"), null)).candidates.size)
    }

    @Test
    fun conversionKnownAnswers() {
        assertEquals(BigDecimal("100"), toCanonical("glucose", "mmol/L", "5.55"))
        assertEquals(BigDecimal("100"), toCanonical("glucose", "mg/dL", "100"))
        assertEquals(BigDecimal("5.55"), fromCanonical("glucose", "mmol/L", "100", 2))
        assertEquals(BigDecimal("5.7"), toCanonical("hba1c", "mmol/mol", "39"))
        assertEquals(BigDecimal("6.5"), toCanonical("hba1c", "mmol/mol", "48"))
        assertEquals(BigDecimal("7.0"), toCanonical("hba1c", "mmol/mol", "53"))
        assertEquals(BigDecimal("39"), fromCanonical("hba1c", "mmol/mol", "5.7", 0))
        assertEquals(BigDecimal("48"), fromCanonical("hba1c", "mmol/mol", "6.5", 0))
        assertEquals(BigDecimal("1.00"), toCanonical("creatinine", "µmol/L", "88.4"))
        assertEquals(BigDecimal("88"), fromCanonical("creatinine", "umol/L", "1", 0))
        assertEquals(BigDecimal("200"), toCanonical("cholesterol_total", "mmol/L", "5.17"))
        assertEquals(BigDecimal("151"), toCanonical("triglycerides", "mmol/L", "1.7"))
        assertEquals(BigDecimal("30"), toCanonical("urea", "mmol/L", "5"))
        assertEquals(BigDecimal("13.5"), toCanonical("hemoglobin", "g/L", "135"))
        assertEquals(BigDecimal("42.0"), toCanonical("hematocrit", "L/L", "0.42"))
        assertEquals(BigDecimal("250"), toCanonical("platelets", "/µL", "250000"))
        assertEquals(BigDecimal("6.5"), toCanonical("wbc", "/mm³", "6500").setScale(1))
        assertEquals(BigDecimal("6.50"), toCanonical("wbc", "x10^3/µL", "6.50"))
        assertEquals(BigDecimal("5.0"), toCanonical("uric_acid", "µmol/L", "297.4"))
        assertEquals(BigDecimal("1.2"), toCanonical("bilirubin_total", "µmol/L", "20.5"))
        assertEquals(BigDecimal("9.0"), toCanonical("calcium", "mmol/L", "2.246"))
        assertEquals(BigDecimal("2.0"), toCanonical("magnesium", "mmol/L", "0.82"))
        assertEquals(BigDecimal("3.1"), toCanonical("phosphorus", "mmol/L", "1"))
        assertEquals(BigDecimal("0.28"), toCanonical("ft4", "pmol/L", "3.6"))
        assertEquals(BigDecimal("50.0"), toCanonical("vitamin_d_25oh", "nmol/L", "124.8"))
        assertEquals(BigDecimal("2371"), toCanonical("vitamin_b12", "pmol/L", "1750"))
        assertEquals(BigDecimal("559"), toCanonical("iron", "µmol/L", "100"))
        assertEquals(BigDecimal("12.0"), toCanonical("crp", "mg/dL", "1.2"))
        assertEquals(BigDecimal("8.8"), toCanonical("albumin_creatinine_ratio", "mg/mmol", "1"))
        assertEquals(BigDecimal("150"), toCanonical("transferrin", "g/L", "1.5"))
    }

    @Test
    fun canonicalOfStoredResultIsDerivedOnRead() {
        fun result(
            analyte: String?,
            unit: String,
        ) = LabResult("1", "r", null, 0, analyte, "x", Comparator.NONE, BigDecimal("5.55"), unit, null)
        assertEquals(BigDecimal("100"), catalogue.canonicalOf(result("glucose", "mmol/l")))
        assertNull(catalogue.canonicalOf(result(null, "mmol/l")))
        assertNull(catalogue.canonicalOf(result("nope", "mmol/l")))
        assertNull(catalogue.canonicalOf(result("glucose", "furlongs")))
        assertNotNull(catalogue.byId("tsh"))
        assertNull(catalogue.byId("nope"))
    }

    @Test
    fun everyUnitOfEveryAnalyteRoundTripsWithinTheScale() = runBlocking {
        for (analyte in catalogue.analytes) {
            for (unit in analyte.units) {
                checkAll(25, Arb.int(1, 1_000_000)) { n ->
                    val value = BigDecimal(n).movePointLeft(2)
                    val extra = analyte.scale + 6
                    val canonical = unit.toCanonical.toCanonical(value, extra)
                    val back = unit.toCanonical.fromCanonical(canonical, extra)
                    val tolerance = BigDecimal.ONE.movePointLeft(analyte.scale)
                    assertTrue(back.subtract(value).abs() <= tolerance, "${analyte.id} ${unit.symbol} $value -> $back")
                }
            }
        }
    }

    @Test
    fun everyFactorIsPositiveExactAndTheCanonicalUnitIsIdentity() {
        for (analyte in catalogue.analytes) {
            val canonical = analyte.units.first { it.symbol == analyte.canonicalUnit }
            assertTrue(canonical.toCanonical.isIdentity)
            analyte.units.forEach {
                assertTrue(it.toCanonical.factor.den > 0 && it.toCanonical.factor.num > 0, "${analyte.id} ${it.symbol}")
            }
            assertTrue(analyte.scale in 0..6)
        }
        assertFalse(Conversion(Rational(2, 1)).isIdentity)
        assertFalse(Conversion(Rational.ONE, Rational(1, 2)).isIdentity)
    }

    @Test
    fun rationalAndBuilderHelpers() {
        assertEquals(Rational(18016, 1000), Rational.of("18.016"))
        assertEquals(Rational(5, 1), Rational.of("5"))
        assertEquals(Rational(10, 884), over("88.4").factor)
        assertEquals(Rational(2, 1), times("2").factor)
        assertThrows(IllegalArgumentException::class.java) { Rational(1, 0) }
        assertThrows(IllegalArgumentException::class.java) { Rational.of("1E+3") }
    }

    private fun spec(
        id: String = "x_one",
        scale: Int = 1,
        units: List<UnitDef> = listOf(UnitDef("u", emptyList(), SAME)),
        canonical: String = "u",
    ) = Analyte(id, AnalyteGroup.OTHER, "Um", "One", emptyList(), canonical, units, scale, null)

    @Test
    fun invalidTablesAreRejectedAtLoad() {
        assertNotNull(AnalyteCatalogue.of(listOf(spec())))
        assertNotNull(AnalyteCatalogue.of(emptyList()))
        assertThrows(IllegalArgumentException::class.java) { AnalyteCatalogue.of(listOf(spec(), spec())) }
        assertThrows(IllegalArgumentException::class.java) { AnalyteCatalogue.of(listOf(spec(id = "X"))) }
        assertThrows(IllegalArgumentException::class.java) { AnalyteCatalogue.of(listOf(spec(id = "a"))) }
        assertThrows(IllegalArgumentException::class.java) { AnalyteCatalogue.of(listOf(spec(scale = 7))) }
        assertThrows(IllegalArgumentException::class.java) { AnalyteCatalogue.of(listOf(spec(scale = -1))) }
        assertNotNull(AnalyteCatalogue.of(listOf(spec().copy(aliases = listOf("()", "ok name")))))
        assertThrows(IllegalArgumentException::class.java) { AnalyteCatalogue.of(listOf(spec(canonical = "missing"))) }
        assertThrows(IllegalArgumentException::class.java) {
            AnalyteCatalogue.of(listOf(spec(units = listOf(UnitDef("u", emptyList(), Conversion(Rational(2, 1)))))))
        }
        assertThrows(IllegalArgumentException::class.java) {
            AnalyteCatalogue.of(listOf(spec(units = listOf(UnitDef("u", emptyList(), SAME), UnitDef("v", emptyList(), Conversion(Rational(0, 1)))))))
        }
        assertThrows(IllegalArgumentException::class.java) {
            AnalyteCatalogue.of(listOf(spec(units = listOf(UnitDef("u", emptyList(), SAME), UnitDef("U", emptyList(), times("2"))))))
        }
    }

    @Test
    fun knownUnitKeysCoverTheCommonSpellings() {
        for (spelling in listOf("x10^3/µL", "10^9/L", "mg/dl", "mmol/mol", "µUI/mL", "ug/dL", "g/L", "%", "U/L")) {
            assertTrue(UnitNormalizer.key(spelling) in catalogue.knownUnitKeys, spelling)
        }
        assertFalse("" in catalogue.knownUnitKeys)
    }
}
