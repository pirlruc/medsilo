package com.pirlruc.medsilo.domain.person

/**
 * One family member on the device. Each person has their own encrypted database file.
 * The default row is the device owner and uses [PersonRegistry.DEFAULT_FILE].
 */
data class PersonRecord(val id: String, val fileName: String, val label: String)

/**
 * Text registry of people. A missing file means the owner is the only person.
 * Decoding never renames the owner's database file.
 */
object PersonRegistry {
    const val DEFAULT_ID: String = "default"
    const val DEFAULT_FILE: String = "medsilo.db"
    const val REGISTRY_FILE: String = "medsilo-people.txt"

    /** The single-person layout used before a registry file exists. */
    fun missing(): List<PersonRecord> = listOf(PersonRecord(DEFAULT_ID, DEFAULT_FILE, "Me"))

    /** Database file for [id]. The default id is always [DEFAULT_FILE]. */
    fun fileName(id: String): String = if (id == DEFAULT_ID) DEFAULT_FILE else "medsilo-$id.db"

    /** Parse [text]. Blank input is the implicit owner. Malformed lines are skipped. */
    fun decode(text: String): List<PersonRecord> {
        if (text.isBlank()) return missing()
        val parsed = text.lineSequence().map { it.trim() }.filter { keep(it) }.mapNotNull { parse(it) }.toList()
        if (parsed.isEmpty()) return missing()
        val rows = if (parsed.any { it.id == DEFAULT_ID }) parsed else missing() + parsed
        return rows.map { pinFile(it) }
    }

    /** One registry record per line. */
    fun encode(records: List<PersonRecord>): String = records.joinToString("\n") { row ->
        "${row.id}|${fileName(row.id)}|${row.label.replace('|', ' ').replace('\n', ' ')}"
    } + "\n"

    /** Append a person. Returns null when the name cannot become a new id. */
    fun add(existing: List<PersonRecord>, label: String): PersonRecord? {
        val id = label.lowercase().filter { it.isLetterOrDigit() }.take(MAX_ID)
        if (id.isEmpty() || id == DEFAULT_ID || existing.any { it.id == id }) return null
        return PersonRecord(id, fileName(id), label.trim())
    }

    /** True when [id] is already in [records]. */
    fun contains(records: List<PersonRecord>, id: String): Boolean = records.any { it.id == id }

    private fun keep(line: String): Boolean = line.isNotEmpty() && !line.startsWith("#")

    private fun parse(line: String): PersonRecord? {
        val parts = line.split('|', limit = 3)
        if (parts.size < 3) return null
        val id = parts[0].trim()
        if (id.isEmpty() || !id.all { it.isLetterOrDigit() }) return null
        return PersonRecord(id, parts[1].trim(), parts[2].trim().ifEmpty { id })
    }

    private fun pinFile(record: PersonRecord): PersonRecord = record.copy(fileName = fileName(record.id))

    private const val MAX_ID: Int = 16
}

/** Preference key for one person. The owner keeps the unprefixed key names. */
object PersonKeys {
    /** Unprefixed for the owner; `person.<id>.<name>` for everyone else. */
    fun of(personId: String, name: String): String = if (personId == PersonRegistry.DEFAULT_ID) name else "person.$personId.$name"
}

/** Mutable id shared by the lock and the database key store. */
class PersonSelection(var id: String = PersonRegistry.DEFAULT_ID)
