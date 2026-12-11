package com.pirlruc.medsilo.domain.lab.parse

/** Hard caps on what the parser reads. Excess input is dropped and reported through `ParsedReport.truncated`. */
data class ParserLimits(
    val maxPages: Int = 12,
    val maxLinesPerPage: Int = 400,
    val maxLineChars: Int = 300,
    val maxTotalChars: Int = 100_000,
    val maxRows: Int = 300,
    val maxTokensPerRow: Int = 40,
)
