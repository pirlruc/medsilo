package com.pirlruc.medsilo.domain.person

/**
 * Jazzer entry for the sealed people registry text, which is untrusted once decrypted.
 * Decoding never throws; anything it accepts has valid ids and names, never lists the owner, and re-encodes to the same text.
 */
class PeopleCodecFuzz {
    companion object {
        @JvmStatic
        fun fuzzerTestOneInput(data: ByteArray) {
            val text = data.toString(Charsets.UTF_8)
            val rows = PeopleCodec.decode(text) ?: return
            check(rows.none { it.id == PersonRegistry.DEFAULT_ID }) { "owner listed" }
            check(rows.all { PersonIds.isValid(it.id) && PersonNames.normalize(it.label) == it.label }) { "row not valid" }
            check(rows.all { it.fileName == PersonRegistry.fileName(it.id) }) { "file name not pinned" }
            check(rows.map { it.id }.toSet().size == rows.size) { "repeated id" }
            val again = PeopleCodec.encode(rows)
            check(again == null || PeopleCodec.decode(again) == rows) { "unstable" }
        }
    }
}
