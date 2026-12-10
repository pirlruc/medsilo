package com.pirlruc.medsilo.domain.record.file

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.Random

internal object Fixtures {
    val key = ByteArray(32) { (it * 7 + 1).toByte() }
    const val PERSON = "default"
    const val ID = "123e4567-e89b-42d3-a456-426614174000"
    const val OTHER_ID = "123e4567-e89b-42d3-a456-426614174001"

    fun plain(size: Int, seed: Long = 1L): ByteArray = ByteArray(size).also { Random(seed).nextBytes(it) }

    fun seal(
        plain: ByteArray,
        person: String = PERSON,
        id: String = ID,
        personKey: ByteArray = key,
        maxPlain: Long = AttachmentFormat.MAX_PLAIN,
        source: InputStream = ByteArrayInputStream(plain),
    ): ByteArray {
        val out = ByteArrayOutputStream()
        AttachmentSealer.seal(personKey, person, id, source, out, maxPlain)
        return out.toByteArray()
    }

    fun open(
        file: ByteArray,
        plainSize: Long,
        person: String = PERSON,
        id: String = ID,
        personKey: ByteArray = key,
        cipherLength: Long = file.size.toLong(),
        source: InputStream = ByteArrayInputStream(file),
    ): DecryptingInputStream = DecryptingInputStream.open(personKey, person, id, source, cipherLength, plainSize)

    fun readAll(file: ByteArray, plainSize: Long, person: String = PERSON, id: String = ID, personKey: ByteArray = key): ByteArray = open(file, plainSize, person, id, personKey).use { it.readBytes() }
}
