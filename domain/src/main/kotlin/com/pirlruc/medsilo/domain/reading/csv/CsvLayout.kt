package com.pirlruc.medsilo.domain.reading.csv

import com.pirlruc.medsilo.domain.reading.GlucoseUnit

/** Where each relied-on column sits in a header record. Columns not named here are never read. */
internal class CsvLayout(
    val format: CsvFormat,
    val headerAt: Int,
    val stamp: Int,
    val date: Int,
    val time: Int,
    val value: Int,
    val unitColumn: Int,
    val context: Int,
    val serial: Int,
    val recordType: Int,
    val typedValues: Map<Int, Int>,
    val headerUnit: GlucoseUnit?,
    val unitConflict: Boolean,
) {
    /** Highest column index a data line must reach for the timestamp. */
    fun stampReach(): Int = maxOf(stamp, date, time)
}

/** Finds the header record among the first non-blank records and maps its columns. */
internal object CsvLayouts {

    /** The layout of the first header-looking record among the first [CsvLimits.HEADER_SEARCH], or null. */
    fun find(records: List<CsvRecord>): CsvLayout? {
        val limit = minOf(records.size, CsvLimits.HEADER_SEARCH)
        var found: CsvLayout? = null
        var i = 0
        while (found == null && i < limit) {
            val names = records[i].cells.map { CsvAliases.header(it) }
            found = libreView(i, names) ?: generic(i, names)
            i += 1
        }
        return found
    }

    private fun HeaderName.stemIs(set: Set<String>): Boolean = !forbidden && stem in set

    private fun List<HeaderName>.first(set: Set<String>): Int = indexOfFirst { it.stemIs(set) }

    private fun List<HeaderName>.at(stem: String): Int = indexOfFirst { !it.forbidden && it.stem == stem }

    private fun libreView(at: Int, names: List<HeaderName>): CsvLayout? {
        val stamp = names.at("device timestamp")
        val type = names.at("record type")
        if (stamp < 0 || type < 0) return null
        val typed = LIBRE_COLUMNS.mapNotNull { (code, stem) -> names.at(stem).takeIf { it >= 0 }?.let { code to it } }.toMap()
        if (typed.isEmpty()) return null
        val units = typed.values.mapNotNull { names[it].unit }.toSet()
        return CsvLayout(
            CsvFormat.LIBREVIEW, at, stamp, -1, -1, -1, -1, -1, names.at("serial number"), type, typed,
            units.singleOrNull(), units.size > 1,
        )
    }

    private fun generic(at: Int, names: List<HeaderName>): CsvLayout? {
        val value = names.first(CsvAliases.value)
        val stamp = names.first(CsvAliases.timestamp)
        val date = names.first(CsvAliases.date)
        val time = names.first(CsvAliases.time)
        if (value < 0 || (stamp < 0 && date < 0)) return null
        val single = stamp >= 0 || time < 0
        val whole = if (stamp >= 0) stamp else date
        return CsvLayout(
            CsvFormat.GENERIC_GLUCOSE, at, if (single) whole else -1, if (single) -1 else date, if (single) -1 else time, value,
            names.first(CsvAliases.unit), names.first(CsvAliases.context), -1, -1, emptyMap(), names[value].unit, false,
        )
    }

    /** Record type code to the stem of its glucose column: historic 0, scan 1, strip 2. */
    private val LIBRE_COLUMNS: Map<Int, String> = mapOf(0 to "historic glucose", 1 to "scan glucose", 2 to "strip glucose")
}
