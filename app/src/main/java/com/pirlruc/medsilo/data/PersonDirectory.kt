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

    /** The registry only when the file exists, can be read, and is not blank; null otherwise. Never a guess. */
    fun readOrNull(): List<PersonRecord>? {
        val text = runCatching { File(directory, PersonRegistry.REGISTRY_FILE).takeIf { it.isFile }?.readText() }.getOrNull()
        return text?.takeIf { it.isNotBlank() }?.let(PersonRegistry::decode)
    }

    /** The record [label] would become, or null when the name is empty or already used. Writes nothing. */
    fun prepare(label: String): PersonRecord? = PersonRegistry.add(read(), label)

    /** Append [record] to the registry file. False when the write failed. */
    fun append(record: PersonRecord): Boolean = write(read() + record)

    /** Remove person [id]; false for the owner, an unknown id, or a failed write. */
    fun remove(id: String): Boolean {
        val remaining = PersonRegistry.remove(read(), id) ?: return false
        return write(remaining)
    }

    private fun write(records: List<PersonRecord>): Boolean = runCatching {
        directory.mkdirs()
        File(directory, PersonRegistry.REGISTRY_FILE).writeText(PersonRegistry.encode(records))
    }.isSuccess
}
