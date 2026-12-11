package com.pirlruc.medsilo.domain.reading.csv

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CsvReaderTest {
    private fun records(text: String): CsvTable.Records = CsvReader.read(text) as CsvTable.Records

    private fun cells(text: String): List<List<String>> = records(text).records.map { it.cells }

    @Test
    fun splitsQuotedCellsWithDelimitersQuotesAndNewlines() {
        val table = records("a,b\n\"x,1\",\"he said \"\"hi\"\"\"\n\"two\nlines\",z\nlast,row")
        assertEquals(listOf(listOf("a", "b"), listOf("x,1", "he said \"hi\""), listOf("two\nlines", "z"), listOf("last", "row")), table.records.map { it.cells })
        assertEquals(listOf(1, 2, 3, 5), table.records.map { it.line })
    }

    @Test
    fun picksTheDelimiterFromTheFirstLines() {
        assertEquals(';', records("a;b;c\n1,5;2;3").delimiter)
        assertEquals('\t', records("a\tb\tc\n1\t2\t3").delimiter)
        assertEquals(',', records("a,b\n1,2").delimiter)
        assertEquals(',', records("single").delimiter)
        assertEquals(',', records("\"a;b;c\",d").delimiter)
    }

    @Test
    fun stripsBomAndDropsBlankLinesAndHandlesLineEndings() {
        assertEquals(listOf(listOf("a", "b"), listOf("c", "d"), listOf("e", "f")), cells("\uFEFFa,b\r\n\r\nc,d\re,f\n\n"))
        assertTrue(records("").records.isEmpty())
        assertTrue(records("   \n\n").records.isEmpty())
    }

    @Test
    fun capsCellsColumnsRecordsAndSize() {
        assertTrue(CsvReader.read("a," + "x".repeat(CsvLimits.MAX_CELL_CHARS) + ",b") is CsvTable.Records)
        assertEquals(CsvTable.TooLarge, CsvReader.read("a," + "x".repeat(CsvLimits.MAX_CELL_CHARS + 1) + ",b"))
        assertEquals(CsvTable.TooLarge, CsvReader.read("\"" + "x".repeat(CsvLimits.MAX_CELL_CHARS + 1)))
        assertTrue(CsvReader.read(List(CsvLimits.MAX_COLUMNS) { "c" }.joinToString(",")) is CsvTable.Records)
        assertEquals(CsvTable.TooLarge, CsvReader.read(List(CsvLimits.MAX_COLUMNS + 1) { "c" }.joinToString(",")))
        assertEquals(CsvLimits.MAX_RECORDS, records("a\n".repeat(CsvLimits.MAX_RECORDS)).records.size)
        assertEquals(CsvTable.TooLarge, CsvReader.read("a\n".repeat(CsvLimits.MAX_RECORDS + 1)))
        assertTrue(CsvReader.read(("a".repeat(199) + "\n").repeat(50_000).take(CsvLimits.MAX_CHARS)) is CsvTable.Records)
        assertEquals(CsvTable.TooLarge, CsvReader.read("\n".repeat(CsvLimits.MAX_CHARS + 1)))
    }

    @Test
    fun anUnterminatedQuoteEndsAtTheEndOfTheText() {
        assertEquals(listOf(listOf("a", "b,c\nd")), cells("a,\"b,c\nd"))
    }

    @Test
    fun aQuoteBeforeTheEndAndALoneCarriageReturnAtTheEnd() {
        assertEquals(listOf(listOf("a\"")), cells("\"a\"\"\""))
        assertEquals(listOf(listOf("a")), cells("a\r"))
        assertEquals(listOf(listOf("a")), cells("a\""))
    }
}
