package com.pirlruc.medsilo.domain.person

import java.security.SecureRandom

/**
 * Random person ids: 16 characters `0-9a-f` from 8 random bytes. 16 is the limit: the reminder rules codec drops a longer
 * id, and the attachment paths accept only letters and digits.
 */
object PersonIds {
    const val LENGTH: Int = 16
    private const val BYTES: Int = LENGTH / 2
    private const val MAX_DRAWS: Int = 64
    private const val HEX: String = "0123456789abcdef"

    /** True for the shape [fresh] makes. The owner's id `default` is not one. */
    fun isValid(id: String): Boolean = id.length == LENGTH && id.all { it in HEX }

    /** A new id for which [taken] is false. Draws again on a collision; fails after [MAX_DRAWS] collisions in a row. */
    fun fresh(random: SecureRandom, taken: (String) -> Boolean): String {
        repeat(MAX_DRAWS) {
            val bytes = ByteArray(BYTES).also(random::nextBytes)
            val id = buildString(LENGTH) {
                bytes.forEach {
                    append(HEX[(it.toInt() shr NIBBLE) and MASK])
                    append(HEX[it.toInt() and MASK])
                }
            }
            if (!taken(id)) return id
        }
        throw IllegalStateException("No free person id.")
    }

    private const val NIBBLE: Int = 4
    private const val MASK: Int = 0xF
}
