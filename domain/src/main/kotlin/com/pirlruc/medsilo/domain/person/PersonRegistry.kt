package com.pirlruc.medsilo.domain.person

/**
 * One family member on the device. Each person has their own encrypted database file.
 * The owner is [PersonRegistry.DEFAULT_ID] and uses [PersonRegistry.DEFAULT_FILE]; every other person has a random id.
 */
data class PersonRecord(val id: String, val fileName: String, val label: String)

/** Constants and file naming of the people on this device. The rows themselves live in [PeopleCodec] text, sealed in a slot. */
object PersonRegistry {
    const val DEFAULT_ID: String = "default"
    const val DEFAULT_FILE: String = "medsilo.db"

    /** Label of the owner row. The screens show their own localized "Me". */
    const val OWNER_LABEL: String = "Me"

    /**
     * What the owner is called in every language the app is translated into ("Me" in English, "Eu" in European Portuguese).
     * No other person may take any of them, whatever the language is when the name is typed. A test keeps this set equal to
     * the `person_me` string of every translation.
     */
    val OWNER_LABELS: Set<String> = setOf(OWNER_LABEL, "Eu")

    /** The owner, who is never listed in the encoded registry. */
    fun owner(): PersonRecord = PersonRecord(DEFAULT_ID, DEFAULT_FILE, OWNER_LABEL)

    /** Database file for [id]. The default id is always [DEFAULT_FILE]. */
    fun fileName(id: String): String = if (id == DEFAULT_ID) DEFAULT_FILE else "medsilo-$id.db"

    /** True when [id] is already in [records]. */
    fun contains(records: List<PersonRecord>, id: String): Boolean = records.any { it.id == id }
}

/** Mutable id of the person whose database is active. */
class PersonSelection(var id: String = PersonRegistry.DEFAULT_ID)
