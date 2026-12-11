package com.pirlruc.medsilo.ui.records

import com.pirlruc.medsilo.domain.reading.ReadingKind
import com.pirlruc.medsilo.ui.imports.ImportOrigin

/** One screen of the records section. */
sealed interface RecordsRoute {
    data object List : RecordsRoute

    data class Detail(val recordId: String) : RecordsRoute

    /** [recordId] null creates a record. */
    data class Edit(val recordId: String?) : RecordsRoute

    data class Viewer(val recordId: String, val attachmentId: String) : RecordsRoute

    /** Review lab values read from [attachmentId], or edit the stored ones when it is null. Ids only, never content. */
    data class LabReview(val recordId: String, val attachmentId: String?) : RecordsRoute

    /** A screen of the trends, readings and import part of the section; none of them belongs to one record. */
    sealed interface HealthRoute : RecordsRoute

    /** Analytes with confirmed lab results. */
    data object Trends : HealthRoute

    /** One analyte's trend, by catalogue id. */
    data class TrendDetail(val analyteId: String) : HealthRoute

    /** Glucose, blood pressure and weight readings. */
    data object Readings : HealthRoute

    /** Add a reading of [kind] ([readingId] null) or edit a manual one. Ids only, never a value. */
    data class ReadingEdit(val kind: ReadingKind, val readingId: String?) : HealthRoute

    /** Import readings from a file or from Health Connect. Nothing read is ever in the route. */
    data class Import(val origin: ImportOrigin) : HealthRoute
}

/** A back-stack entry. [key] is unique per push and names the entry's state-holder store. */
data class NavEntry(val key: String, val route: RecordsRoute)

/** Back-stack rules of the records section. Pure, so every path is unit-tested. */
object RecordsNav {
    private const val SEP = '|'

    fun start(key: String): List<NavEntry> = listOf(NavEntry(key, RecordsRoute.List))

    fun push(stack: List<NavEntry>, route: RecordsRoute, key: String): List<NavEntry> = stack + NavEntry(key, route)

    /** The stack after Back. The list is the root and is never popped; leaving it is the host's job. */
    fun pop(stack: List<NavEntry>): List<NavEntry> = if (stack.size > 1) stack.dropLast(1) else stack

    /** After a save: an edit of a new record turns into that record's detail; an edit of an existing one closes. */
    fun saved(stack: List<NavEntry>, recordId: String, key: String): List<NavEntry> {
        val top = stack.last().route
        if (top !is RecordsRoute.Edit) return stack
        val below = pop(stack)
        return if (top.recordId == null) push(below, RecordsRoute.Detail(recordId), key) else below
    }

    /** After a delete, or when a record is gone: drop every entry of [recordId]. */
    fun closeRecord(stack: List<NavEntry>, recordId: String): List<NavEntry> {
        val kept = stack.filterNot { recordOf(it.route) == recordId }
        return kept.ifEmpty { stack.take(1) }
    }

    fun encode(stack: List<NavEntry>): ArrayList<String> = ArrayList(stack.map(::encode))

    /** The saved stack, or a fresh one when nothing usable was saved. */
    fun decode(saved: List<String>, key: () -> String): List<NavEntry> {
        val entries = saved.mapNotNull(::decode)
        return if (entries.size == saved.size && entries.firstOrNull()?.route == RecordsRoute.List) entries else start(key())
    }

    private fun recordOf(route: RecordsRoute): String? = when (route) {
        RecordsRoute.List -> null
        is RecordsRoute.Detail -> route.recordId
        is RecordsRoute.Edit -> route.recordId
        is RecordsRoute.Viewer -> route.recordId
        is RecordsRoute.LabReview -> route.recordId
        is RecordsRoute.HealthRoute -> null
    }

    private fun encode(entry: NavEntry): String {
        val parts = when (val route = entry.route) {
            RecordsRoute.List -> listOf("list")
            is RecordsRoute.Detail -> listOf("detail", route.recordId)
            is RecordsRoute.Edit -> listOf("edit", route.recordId.orEmpty())
            is RecordsRoute.Viewer -> listOf("viewer", route.recordId, route.attachmentId)
            is RecordsRoute.LabReview -> listOf("lab", route.recordId, route.attachmentId.orEmpty())
            is RecordsRoute.HealthRoute -> HealthRoutes.encode(route)
        }
        return (listOf(entry.key) + parts).joinToString(SEP.toString())
    }

    private fun decode(line: String): NavEntry? {
        val parts = line.split(SEP)
        val route = when (parts.getOrNull(1) to parts.size) {
            "list" to 2 -> RecordsRoute.List
            "detail" to 3 -> RecordsRoute.Detail(parts[2])
            "edit" to 3 -> RecordsRoute.Edit(parts[2].ifEmpty { null })
            "viewer" to 4 -> RecordsRoute.Viewer(parts[2], parts[3])
            "lab" to 4 -> RecordsRoute.LabReview(parts[2], parts[3].ifEmpty { null })
            else -> HealthRoutes.decode(parts)
        }
        return route?.let { NavEntry(parts[0], it) }
    }
}

/** Encoding of the trend, readings and import routes; split from [RecordsNav] to keep each mapping small. */
private object HealthRoutes {
    fun encode(route: RecordsRoute.HealthRoute): List<String> = when (route) {
        RecordsRoute.Trends -> listOf("trends")
        is RecordsRoute.TrendDetail -> listOf("trend", route.analyteId)
        RecordsRoute.Readings -> listOf("readings")
        is RecordsRoute.ReadingEdit -> listOf("reading", route.kind.name, route.readingId.orEmpty())
        is RecordsRoute.Import -> listOf("import", route.origin.name)
    }

    /** The route in [parts] (entry key first), or null for anything unknown. */
    fun decode(parts: List<String>): RecordsRoute? = when (parts.getOrNull(1) to parts.size) {
        "trends" to 2 -> RecordsRoute.Trends
        "trend" to 3 -> RecordsRoute.TrendDetail(parts[2])
        "readings" to 2 -> RecordsRoute.Readings
        "reading" to 4 -> kind(parts[2])?.let { RecordsRoute.ReadingEdit(it, parts[3].ifEmpty { null }) }
        "import" to 3 -> ImportOrigin.entries.firstOrNull { it.name == parts[2] }?.let(RecordsRoute::Import)
        else -> null
    }

    private fun kind(name: String): ReadingKind? = ReadingKind.entries.firstOrNull { it.name == name }
}
