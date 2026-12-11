package com.pirlruc.medsilo.domain.reading.csv

import java.io.File

/** Loads the synthetic CSV exports under `fixtures/synthetic/readings`. */
internal object CsvFixtures {
    private val dir = File("../fixtures/synthetic/readings")

    fun text(name: String): String {
        val text = File(dir, name).readText()
        check("SYNTHETIC-FIXTURE" in text) { "fixture $name lost its marker" }
        return text
    }

    fun parsed(
        name: String,
        hints: CsvHints = CsvHints(),
    ): CsvParseResult.Parsed = ReadingCsvParser.parse(text(name), hints) as CsvParseResult.Parsed
}
