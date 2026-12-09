package com.pirlruc.medsilo.domain.person

/**
 * Jazzer entry for the on-disk people registry, which is untrusted text.
 * Decoding must never throw, always yields the owner, and must be stable under re-encoding.
 */
class PersonRegistryFuzz {
    companion object {
        @JvmStatic
        fun fuzzerTestOneInput(data: ByteArray) {
            val rows = PersonRegistry.decode(data.toString(Charsets.UTF_8))
            check(rows.any { it.id == PersonRegistry.DEFAULT_ID }) { "owner missing" }
            check(rows.all { it.fileName == PersonRegistry.fileName(it.id) }) { "file name not pinned" }
            val again = PersonRegistry.decode(PersonRegistry.encode(rows))
            check(again.map { it.id } == rows.map { it.id }) { "ids unstable" }
        }
    }
}
