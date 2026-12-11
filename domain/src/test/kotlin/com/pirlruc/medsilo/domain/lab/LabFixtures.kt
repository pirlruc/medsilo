package com.pirlruc.medsilo.domain.lab

import com.pirlruc.medsilo.domain.lab.parse.LabReportParser
import com.pirlruc.medsilo.domain.lab.parse.OcrBox
import com.pirlruc.medsilo.domain.lab.parse.OcrDocument
import com.pirlruc.medsilo.domain.lab.parse.OcrLine
import com.pirlruc.medsilo.domain.lab.parse.OcrPage
import com.pirlruc.medsilo.domain.lab.parse.ParsedReport
import com.pirlruc.medsilo.domain.lab.parse.ParsedRow
import java.io.File
import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

internal object LabFixtures {
    val TODAY: LocalDate = LocalDate.of(2026, 12, 10)
    private val dir = File("../fixtures/synthetic/labs")

    fun lines(name: String): List<String> {
        val all = File(dir, name).readLines()
        check(all.first().startsWith("SYNTHETIC-FIXTURE")) { "fixture $name lost its marker" }
        return all.drop(1)
    }

    fun text(name: String): OcrDocument = doc(lines(name))

    fun doc(lines: List<String>): OcrDocument = OcrDocument(listOf(OcrPage(800, 1000, lines.map { OcrLine(it) })))

    fun columns(): OcrDocument {
        val root = Json.parseToJsonElement(File(dir, "report-columns.json").readText()).jsonObject
        check(root.getValue("marker").jsonPrimitive.content.startsWith("SYNTHETIC-FIXTURE"))
        val pages =
            root.getValue("pages").jsonArray.map { page ->
                val p = page.jsonObject
                OcrPage(p.int("width"), p.int("height"), p.getValue("lines").jsonArray.map(::line))
            }
        return OcrDocument(pages)
    }

    private fun JsonObject.int(key: String): Int = getValue(key).jsonPrimitive.int

    private fun line(element: kotlinx.serialization.json.JsonElement): OcrLine {
        val o = element.jsonObject
        val box: JsonArray = o.getValue("box").jsonArray
        val b = box.map { it.jsonPrimitive.int }
        return OcrLine(o.getValue("text").jsonPrimitive.content, OcrBox(b[0], b[1], b[2], b[3]))
    }

    fun parse(doc: OcrDocument): ParsedReport = LabReportParser.parse(doc, TODAY)

    fun parse(name: String): ParsedReport = parse(text(name))

    fun ParsedReport.row(
        id: String,
        index: Int = 0,
    ): ParsedRow = rows.filter { it.analyteId == id }[index]
}
