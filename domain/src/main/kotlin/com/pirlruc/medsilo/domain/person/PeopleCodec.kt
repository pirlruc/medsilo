package com.pirlruc.medsilo.domain.person

import java.text.Normalizer

/** Rules for a person's display name. */
object PersonNames {
    const val MAX_LENGTH: Int = 60

    /**
     * [raw] in Unicode composed form (NFC), trimmed, with control characters turned into spaces, or null when empty or longer
     * than [MAX_LENGTH]. One letter written two ways is one name.
     */
    fun normalize(raw: String): String? {
        val composed = Normalizer.normalize(raw, Normalizer.Form.NFC)
        val text = composed.map { if (Character.isISOControl(it)) ' ' else it }.joinToString("").trim()
        return text.takeIf { it.isNotEmpty() && it.length <= MAX_LENGTH }
    }

    /** True when two names are the same ignoring case. */
    fun same(a: String, b: String): Boolean = a.equals(b, ignoreCase = true)
}

/**
 * Text form of the registry of people, sealed in the `lock.people` slot:
 * a header line, then one `P|<id>|<label>` line per person. The owner is not listed, and the label is the last field, so it
 * may hold `|`. Decoding is strict, against a frozen label rule that does not follow the input normalizer: one bad line, a repeated id or another header makes the whole value unreadable.
 */
object PeopleCodec {
    const val HEADER: String = "medsilo.people.v1"
    private const val ROW: String = "P"

    /** The text for [rows], or null when it would not read back equal. Labels are written as given, so normalize them first. */
    fun encode(rows: List<PersonRecord>): String? {
        val text = buildString {
            append(HEADER).append('\n')
            rows.forEach { append(ROW).append('|').append(it.id).append('|').append(it.label).append('\n') }
        }
        val survives = String(text.toByteArray(Charsets.UTF_8), Charsets.UTF_8) == text
        return text.takeIf { survives && decode(it) == rows }
    }

    /** The rows of [text], or null when anything about it is wrong. */
    fun decode(text: String): List<PersonRecord>? {
        if (!text.endsWith("\n")) return null
        val lines = text.dropLast(1).split('\n')
        if (lines.first() != HEADER) return null
        val rows = lines.drop(1).map { row(it) ?: return null }
        return rows.takeIf { list -> list.map { it.id }.toSet().size == list.size }
    }

    private fun row(line: String): PersonRecord? {
        val parts = line.split('|', limit = 3)
        if (parts.size != 3 || parts[0] != ROW) return null
        val id = parts[1]
        val label = parts[2]
        if (!PersonIds.isValid(id) || !validLabel(label)) return null
        return PersonRecord(id, PersonRegistry.fileName(id), label)
    }

    /**
     * The label rule of format v1, frozen: trimmed, no control characters, 1 to [PersonNames.MAX_LENGTH] UTF-16 units. It does
     * not depend on [PersonNames.normalize], so a later change to the input rules (or a label in another Unicode form) cannot
     * make a stored registry unreadable. Composing to NFC happens when a name is created, never when one is read.
     */
    private fun validLabel(label: String): Boolean =
        label.isNotEmpty() && label.length <= PersonNames.MAX_LENGTH && label == label.trim() && label.none { Character.isISOControl(it) }
}
