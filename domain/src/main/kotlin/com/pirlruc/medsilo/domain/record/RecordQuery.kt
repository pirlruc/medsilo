package com.pirlruc.medsilo.domain.record

/**
 * Filters of the records list. All parts combine with AND.
 *
 * [text] is free text (see [FtsQuery]). [fromEpochDay] and [toEpochDay] are inclusive and select
 * every record whose day or day range overlaps them. [tags] are tag names; a record needs all of them.
 */
data class RecordQuery(
    val text: String = "",
    val types: Set<RecordType> = emptySet(),
    val fromEpochDay: Long? = null,
    val toEpochDay: Long? = null,
    val tags: Set<String> = emptySet(),
)
