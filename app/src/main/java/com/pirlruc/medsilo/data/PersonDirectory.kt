package com.pirlruc.medsilo.data

import com.pirlruc.medsilo.domain.person.PersonRecord
import com.pirlruc.medsilo.domain.person.PersonRegistry
import java.io.File

/** Registry file beside the databases. Reading a missing file does not move the owner's database. */
class PersonDirectory(private val directory: File) {
    /** People on this device. A missing or blank file is the owner alone. */
    fun read(): List<PersonRecord> {
        val file = File(directory, PersonRegistry.REGISTRY_FILE)
        if (!file.isFile) return PersonRegistry.missing()
        return PersonRegistry.decode(file.readText())
    }

    /** Adds a person; null when the name is empty or already used. */
    fun create(label: String): PersonRecord? {
        val current = read()
        val created = PersonRegistry.add(current, label) ?: return null
        directory.mkdirs()
        File(directory, PersonRegistry.REGISTRY_FILE).writeText(PersonRegistry.encode(current + created))
        return created
    }
}
