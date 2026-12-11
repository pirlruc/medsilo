package com.pirlruc.medsilo.domain.lab

import com.pirlruc.medsilo.domain.lab.AnalyteGroup.GLUCOSE
import com.pirlruc.medsilo.domain.lab.AnalyteGroup.HEMATOLOGY
import com.pirlruc.medsilo.domain.lab.AnalyteGroup.INFLAMMATION
import com.pirlruc.medsilo.domain.lab.AnalyteGroup.IONS
import com.pirlruc.medsilo.domain.lab.AnalyteGroup.LIPIDS
import com.pirlruc.medsilo.domain.lab.AnalyteGroup.LIVER
import com.pirlruc.medsilo.domain.lab.AnalyteGroup.OTHER
import com.pirlruc.medsilo.domain.lab.AnalyteGroup.RENAL
import com.pirlruc.medsilo.domain.lab.AnalyteGroup.THYROID
import com.pirlruc.medsilo.domain.lab.AnalyteGroup.URINE
import com.pirlruc.medsilo.domain.lab.AnalyteGroup.VITAMINS_IRON

/*
 * The analyte table. Ids are a persisted contract (lab_result.analyte_id): never rename or remove one.
 *
 * Every conversion factor below is derived from a molar mass (IUPAC standard atomic weights, 2021, rounded as the
 * clinical SI-conversion tables round them) or is an exact decimal power. The factor is `canonical = value * factor`
 * (`times`) or `canonical = value / divisor` (`over`). A unit whose factor could not be derived is not listed, so the
 * row keeps its printed unit and gets no canonical value.
 */

private val COUNT_RANGE = "0.1".."500"

private fun AnalyteBuilder.countUnits() {
    canonicalAliases("10^9/L", "x10^9/L", "G/L")
    // 10^3/uL is the same number of cells per litre as 10^9/L: 10^3 / 10^-6 L = 10^9 / L (exact).
    unit("x10^3/µL", SAME, "10^3/µL", "x10^3/mm3", "10^3/mm3", "K/µL")
    // 1 /uL = 10^6 /L = 10^-3 x10^9/L, so divide by 1000 (exact). 1 mm3 = 1 uL.
    unit("/µL", over("1000"))
    unit("/mm³", over("1000"))
}

private fun CatalogueBuilder.hematology() {
    analyte("hemoglobin", HEMATOLOGY, "Hemoglobina" to "Hemoglobin", "g/dL", 1, "1".."30") {
        aliases("hb", "hgb", "haemoglobin")
        unit("g/L", over("10")) // 1 g/dL = 10 g/L (exact)
    }
    analyte("hematocrit", HEMATOLOGY, "Hematócrito" to "Hematocrit", "%", 1, "5".."80") {
        aliases("hct")
        unit("L/L", times("100")) // fraction to percent (exact)
    }
    analyte("rbc", HEMATOLOGY, "Eritrócitos" to "Red blood cells", "x10^12/L", 2, "0.5".."10") {
        aliases("hemacias", "globulos vermelhos", "rbc", "red blood cell count")
        canonicalAliases("10^12/L", "T/L")
        unit("x10^6/µL", SAME, "10^6/µL", "x10^6/mm3", "10^6/mm3", "M/µL") // 10^6 / 10^-6 L = 10^12 / L (exact)
    }
    analyte("mcv", HEMATOLOGY, "Volume globular médio" to "Mean corpuscular volume", "fL", 1, "40".."200") {
        aliases("vgm", "vcm", "mcv")
        unit("µm³", SAME) // 1 um3 = 1 fL (exact)
    }
    analyte("mch", HEMATOLOGY, "Hemoglobina globular média" to "Mean corpuscular hemoglobin", "pg", 1, "5".."80") {
        aliases("hgm", "hcm", "mch")
    }
    analyte(
        "mchc",
        HEMATOLOGY,
        "Concentração de hemoglobina globular média" to "Mean corpuscular hemoglobin concentration",
        "g/dL",
        1,
        "10".."50",
    ) {
        aliases("chgm", "chcm", "mchc")
        unit("g/L", over("10"))
    }
    analyte("rdw", HEMATOLOGY, "Amplitude de distribuição dos eritrócitos" to "Red cell distribution width", "%", 1, "5".."40") {
        aliases("rdw", "rdw cv", "adm")
    }
    analyte("wbc", HEMATOLOGY, "Leucócitos" to "White blood cells", "x10^9/L", 2, COUNT_RANGE, countLike = true) {
        aliases("globulos brancos", "wbc", "white blood cell count")
        countUnits()
    }
    differential()
    analyte("platelets", HEMATOLOGY, "Plaquetas" to "Platelets", "x10^9/L", 0, "1".."3000", countLike = true) {
        aliases("plt", "trombocitos", "contagem de plaquetas")
        countUnits()
    }
    analyte("mpv", HEMATOLOGY, "Volume plaquetário médio" to "Mean platelet volume", "fL", 1, "3".."30") {
        aliases("vpm", "mpv")
    }
    analyte("esr", HEMATOLOGY, "Velocidade de sedimentação" to "Erythrocyte sedimentation rate", "mm/h", 0, "0".."200") {
        aliases("vhs", "esr", "velocidade de sedimentacao 1a hora")
        canonicalAliases("mm/1h", "mm/hr")
    }
}

private fun CatalogueBuilder.differential() {
    val cells =
        listOf(
            Triple("neutrophils", "Neutrófilos", "Neutrophils"),
            Triple("lymphocytes", "Linfócitos", "Lymphocytes"),
            Triple("monocytes", "Monócitos", "Monocytes"),
            Triple("eosinophils", "Eosinófilos", "Eosinophils"),
            Triple("basophils", "Basófilos", "Basophils"),
        )
    for ((id, pt, en) in cells) {
        // The same name is printed for the count and the percentage; the printed unit tells them apart.
        analyte("${id}_abs", HEMATOLOGY, "$pt absolutos" to "$en (absolute)", "x10^9/L", 2, "0".."100", countLike = true) {
            aliases(pt, en)
            countUnits()
        }
        analyte("${id}_pct", HEMATOLOGY, "$pt percentuais" to "$en (percent)", "%", 1, "0".."100") {
            aliases(pt, en)
        }
    }
}

private fun CatalogueBuilder.glucoseAndLipids() {
    analyte("glucose", GLUCOSE, "Glicose" to "Glucose", "mg/dL", 0, "10".."1500") {
        aliases("glicemia", "glicose em jejum", "glicemia em jejum", "glucose fasting", "glu")
        // Glucose C6H12O6, M = 180.156 g/mol: 1 mmol/L = 18.0156 mg/dL, tabulated as 18.016.
        unit("mmol/L", times("18.016"))
    }
    analyte("hba1c", GLUCOSE, "Hemoglobina glicada" to "Glycated hemoglobin", "%", 1, "2".."20") {
        aliases("hba1c", "hemoglobina a1c", "hemoglobina glicosilada", "a1c", "hb a1c", "glycohemoglobin")
        // IFCC to NGSP master equation (Hoelzel 2004; Geistanger 2008): NGSP% = 0.09148 * IFCC + 2.152.
        unit("mmol/mol", Conversion(Rational.of("0.09148"), Rational.of("2.152")))
    }
    val lipids =
        listOf(
            Triple("cholesterol_total", "Colesterol total" to "Total cholesterol", "20".."1000"),
            Triple("cholesterol_hdl", "Colesterol HDL" to "HDL cholesterol", "5".."300"),
            Triple("cholesterol_ldl", "Colesterol LDL" to "LDL cholesterol", "5".."800"),
            Triple("cholesterol_non_hdl", "Colesterol não-HDL" to "Non-HDL cholesterol", "10".."900"),
            Triple("cholesterol_vldl", "Colesterol VLDL" to "VLDL cholesterol", "1".."300"),
        )
    for ((id, names, range) in lipids) {
        analyte(id, LIPIDS, names, "mg/dL", 0, range) {
            if (id == "cholesterol_total") aliases("colesterol", "cholesterol")
            // Cholesterol C27H46O, M = 386.65 g/mol: 1 mmol/L = 38.665 mg/dL, tabulated as 38.67.
            unit("mmol/L", times("38.67"))
        }
    }
    analyte("triglycerides", LIPIDS, "Triglicerídeos" to "Triglycerides", "mg/dL", 0, "10".."5000") {
        aliases("trigliceridos", "tg")
        // Average triglyceride M = 885.7 g/mol (triolein-based clinical tables): 1 mmol/L = 88.57 mg/dL.
        unit("mmol/L", times("88.57"))
    }
}

private fun CatalogueBuilder.renalAndLiver() {
    analyte("creatinine", RENAL, "Creatinina" to "Creatinine", "mg/dL", 2, "0.1".."30") {
        aliases("creatinine", "creatinina serica", "creat")
        // Creatinine C4H7N3O, M = 113.12 g/mol: 1 mg/dL = 88.40 umol/L.
        unit("µmol/L", over("88.4"))
    }
    analyte("urea", RENAL, "Ureia" to "Urea", "mg/dL", 0, "2".."400") {
        aliases("urea", "ureia serica")
        // Urea CH4N2O, M = 60.06 g/mol: 1 mmol/L = 6.006 mg/dL of urea (not urea nitrogen).
        unit("mmol/L", times("6.006"))
    }
    analyte("uric_acid", RENAL, "Ácido úrico" to "Uric acid", "mg/dL", 1, "0.5".."30") {
        aliases("acido urico", "uricemia")
        // Uric acid C5H4N4O3, M = 168.11 g/mol: 1 mg/dL = 59.48 umol/L.
        unit("µmol/L", over("59.48"))
    }
    analyte("egfr", RENAL, "Taxa de filtração glomerular estimada" to "Estimated GFR", "mL/min/1.73m²", 0, "1".."200") {
        aliases("egfr", "tfg", "tfge", "gfr", "taxa de filtracao glomerular", "tfg estimada", "ckd epi", "egfr ckd epi")
        canonicalAliases("mL/min/1,73m²", "mL/min")
    }
    analyte("albumin_creatinine_ratio", RENAL, "Relação albumina/creatinina" to "Albumin-creatinine ratio", "mg/g", 1, "0".."30000") {
        aliases("rac", "acr", "relacao albumina creatinina urinaria", "albumina creatinina")
        // 1 mg/mmol creatinine = 1 mg per 113.12 mg = 8.84 mg/g (KDIGO conversion table).
        unit("mg/mmol", times("8.84"))
    }
    analyte("ast", LIVER, "Aspartato aminotransferase" to "Aspartate aminotransferase", "U/L", 0, "1".."10000") {
        aliases("ast", "tgo", "got", "aspartato transaminase")
        canonicalAliases("UI/L", "IU/L")
    }
    analyte("alt", LIVER, "Alanina aminotransferase" to "Alanine aminotransferase", "U/L", 0, "1".."10000") {
        aliases("alt", "tgp", "gpt", "alanina transaminase")
        canonicalAliases("UI/L", "IU/L")
    }
    analyte("ggt", LIVER, "Gama glutamil transferase" to "Gamma-glutamyl transferase", "U/L", 0, "1".."5000") {
        aliases("ggt", "gama gt", "gamma gt", "γ gt", "gt")
        canonicalAliases("UI/L", "IU/L")
    }
    analyte("alp", LIVER, "Fosfatase alcalina" to "Alkaline phosphatase", "U/L", 0, "1".."5000") {
        aliases("alp", "fal")
        canonicalAliases("UI/L", "IU/L")
    }
    analyte("ldh", LIVER, "Lactato desidrogenase" to "Lactate dehydrogenase", "U/L", 0, "1".."10000") {
        aliases("ldh", "desidrogenase lactica")
        canonicalAliases("UI/L", "IU/L")
    }
    // Bilirubin C33H36N4O6, M = 584.66 g/mol: 1 mg/dL = 17.10 umol/L.
    analyte("bilirubin_total", LIVER, "Bilirrubina total" to "Total bilirubin", "mg/dL", 1, "0.05".."50") {
        aliases("bilirrubina", "bilirubina total")
        unit("µmol/L", over("17.1"))
    }
    analyte("bilirubin_direct", LIVER, "Bilirrubina direta" to "Direct bilirubin", "mg/dL", 1, "0.05".."50") {
        aliases("bilirrubina conjugada", "bilirrubina directa", "bilirubina direta")
        unit("µmol/L", over("17.1"))
    }
    analyte("albumin", LIVER, "Albumina" to "Albumin", "g/dL", 1, "0.5".."8") {
        aliases("albumina serica")
        unit("g/L", over("10"))
    }
    analyte("protein_total", LIVER, "Proteínas totais" to "Total protein", "g/dL", 1, "1".."15") {
        aliases("proteina total", "total protein")
        unit("g/L", over("10"))
    }
}

private fun CatalogueBuilder.ionsAndThyroid() {
    for (
    (id, names, range) in
    listOf(
        Triple("sodium", "Sódio" to "Sodium", "80".."200"),
        Triple("potassium", "Potássio" to "Potassium", "1".."12"),
        Triple("chloride", "Cloreto" to "Chloride", "50".."150"),
    )
    ) {
        analyte(id, IONS, names, "mmol/L", 1, range) {
            when (id) {
                "sodium" -> aliases("na", "sodio")
                "potassium" -> aliases("k", "potassio")
                else -> aliases("cl", "cloro", "cloretos")
            }
            unit("mEq/L", SAME) // monovalent ion: 1 mEq = 1 mmol (exact)
        }
    }
    // Calcium M = 40.078 g/mol: 1 mmol/L = 4.008 mg/dL. Magnesium M = 24.305: 2.431. Phosphorus (as P) M = 30.974: 3.097.
    analyte("calcium", IONS, "Cálcio" to "Calcium", "mg/dL", 1, "2".."20") {
        aliases("calcio total", "ca", "calcemia")
        unit("mmol/L", times("4.008"))
    }
    analyte("magnesium", IONS, "Magnésio" to "Magnesium", "mg/dL", 1, "0.3".."10") {
        aliases("magnesemia")
        unit("mmol/L", times("2.431"))
    }
    analyte("phosphorus", IONS, "Fósforo" to "Phosphorus", "mg/dL", 1, "0.5".."20") {
        aliases("fosforo inorganico", "fosfato", "fosforemia", "phosphate")
        unit("mmol/L", times("3.097"))
    }
    analyte("tsh", THYROID, "TSH" to "Thyroid-stimulating hormone", "µUI/mL", 2, "0.001".."500") {
        aliases("tirotropina", "hormona estimuladora da tiroide", "thyrotropin", "tsh 3a geracao")
        canonicalAliases("µIU/mL", "mU/L")
        unit("mUI/L", SAME, "mIU/L") // 1 uIU/mL = 1 mIU/L (exact)
    }
    // L-thyroxine C15H11I4NO4, M = 776.87 g/mol: 1 ng/dL = 12.871 pmol/L.
    analyte("ft4", THYROID, "T4 livre" to "Free T4", "ng/dL", 2, "0.1".."10") {
        aliases("ft4", "tiroxina livre", "free thyroxine", "t4l")
        unit("pmol/L", over("12.871"))
    }
    // L-triiodothyronine C15H12I3NO4, M = 650.97 g/mol: 1 pmol/L = 0.651 pg/mL.
    analyte("ft3", THYROID, "T3 livre" to "Free T3", "pg/mL", 2, "0.1".."30") {
        aliases("ft3", "triiodotironina livre", "free triiodothyronine")
        unit("pmol/L", times("0.651"))
    }
    analyte("anti_tpo", THYROID, "Anticorpos anti-peroxidase tiroideia" to "Anti-TPO antibodies", "UI/mL", 1, "0".."10000") {
        aliases("anti tpo", "atpo", "anticorpos anti tpo", "tpo ab")
        canonicalAliases("IU/mL")
    }
}

private fun CatalogueBuilder.vitaminsAndOthers() {
    // 25-OH vitamin D C27H44O2, M = 400.64 g/mol: 1 ng/mL = 2.496 nmol/L.
    analyte("vitamin_d_25oh", VITAMINS_IRON, "25-OH Vitamina D" to "25-hydroxyvitamin D", "ng/mL", 1, "1".."300") {
        aliases("vitamina d", "25 hidroxivitamina d", "vitamin d", "25 oh vitamin d", "calcidiol", "25 hydroxyvitamin d")
        canonicalAliases("µg/L")
        unit("nmol/L", over("2.496"))
    }
    // Cyanocobalamin C63H88CoN14O14P, M = 1355.37 g/mol: 1 pmol/L = 1.355 pg/mL.
    analyte("vitamin_b12", VITAMINS_IRON, "Vitamina B12" to "Vitamin B12", "pg/mL", 0, "20".."5000") {
        aliases("b12", "cobalamina", "cianocobalamina")
        unit("pmol/L", times("1.355"))
    }
    // Folic acid C19H19N7O6, M = 441.40 g/mol: 1 nmol/L = 0.4414 ng/mL.
    analyte("folate", VITAMINS_IRON, "Ácido fólico" to "Folate", "ng/mL", 1, "0.5".."100") {
        aliases("folato", "folatos", "vitamina b9")
        canonicalAliases("µg/L")
        unit("nmol/L", times("0.4414"))
    }
    analyte("ferritin", VITAMINS_IRON, "Ferritina" to "Ferritin", "ng/mL", 0, "1".."10000") {
        canonicalAliases("µg/L") // 1 ng/mL = 1 ug/L (exact)
    }
    // Iron, A = 55.845: 1 umol/L = 5.5845 ug/dL, tabulated as 5.585.
    analyte("iron", VITAMINS_IRON, "Ferro" to "Iron", "µg/dL", 0, "5".."1000") {
        aliases("ferro serico", "iron", "fe")
        unit("µmol/L", times("5.585"))
    }
    analyte("transferrin", VITAMINS_IRON, "Transferrina" to "Transferrin", "mg/dL", 0, "20".."800") {
        unit("g/L", times("100")) // 1 g/L = 100 mg/dL (exact)
    }
    analyte("transferrin_saturation", VITAMINS_IRON, "Saturação da transferrina" to "Transferrin saturation", "%", 0, "1".."100") {
        aliases("saturacao de transferrina", "indice de saturacao da transferrina", "ist", "tsat")
    }
    analyte("crp", INFLAMMATION, "Proteína C reativa" to "C-reactive protein", "mg/L", 1, "0".."500") {
        aliases("proteina c reactiva", "proteina c reativa", "pcr", "crp")
        unit("mg/dL", times("10")) // 1 mg/dL = 10 mg/L (exact)
    }
    analyte("psa_total", OTHER, "PSA total" to "Total PSA", "ng/mL", 2, "0".."10000") {
        aliases("psa", "antigenio prostatico especifico", "prostate specific antigen")
        canonicalAliases("µg/L")
    }
    analyte("inr", OTHER, "INR" to "International normalized ratio", "", 2, "0.5".."20") {
        aliases("razao normalizada internacional", "indice normalizado internacional")
        canonicalAliases("ratio")
    }
}

private fun CatalogueBuilder.urine() {
    analyte("urine_ph", URINE, "pH urinário" to "Urine pH", "", 1, "3".."10") {
        aliases("ph", "ph urinario", "ph urina")
    }
    analyte("urine_density", URINE, "Densidade urinária" to "Urine specific gravity", "", 3, "1.000".."1.060") {
        aliases("densidade", "peso especifico", "specific gravity", "densidade relativa")
    }
    analyte("urine_creatinine", URINE, "Creatinina urinária" to "Urine creatinine", "mg/dL", 0, "1".."600") {
        aliases("creatinina urina", "urine creatinine")
    }
    analyte("urine_albumin", URINE, "Albumina urinária" to "Urine albumin", "mg/L", 1, "0".."20000") {
        aliases("albumina urina", "microalbuminuria", "albuminuria")
    }
    analyte("urine_leukocytes", URINE, "Leucócitos na urina" to "Urine leukocytes", "/µL", 0, "0".."100000", countLike = true) {
        aliases("leucocitos", "leucocitos urina", "leucocituria", "leukocytes")
        canonicalAliases("/mm³")
    }
    analyte("urine_erythrocytes", URINE, "Eritrócitos na urina" to "Urine erythrocytes", "/µL", 0, "0".."100000", countLike = true) {
        aliases("eritrocitos", "hemacias", "eritrocitos urina", "eritrocituria")
        canonicalAliases("/mm³")
    }
}

/** The release 0.3.0 analyte table. */
internal val SPECS: List<Analyte> =
    catalogue {
        hematology()
        glucoseAndLipids()
        renalAndLiver()
        ionsAndThyroid()
        vitaminsAndOthers()
        urine()
    }
