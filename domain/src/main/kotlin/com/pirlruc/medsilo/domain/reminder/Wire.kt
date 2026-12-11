package com.pirlruc.medsilo.domain.reminder

import com.pirlruc.medsilo.domain.medication.DoseSlot
import com.pirlruc.medsilo.domain.medication.MedicationValidator

/** Line and field helpers shared by the reminder codecs. Everything here is total. */
internal object Wire {
    private const val SEP = '|'

    /** What [rows] found in persisted text. */
    sealed interface Rows {
        /** No text: an empty value. */
        data object Missing : Rows

        /** Wrong header or too large. */
        data object Bad : Rows

        /** The rows after the header, each split on the separator. */
        data class Found(val rows: List<List<String>>) : Rows
    }

    fun rows(text: String?, header: String): Rows {
        if (text.isNullOrBlank()) return Rows.Missing
        if (text.length > ReminderLimits.MAX_CHARS) return Rows.Bad
        val lines = text.split('\n')
        if (lines.first() != header) return Rows.Bad
        return Rows.Found(lines.drop(1).filter { it.isNotEmpty() }.map { it.split(SEP) })
    }

    fun long(text: String, range: LongRange): Long? = text.toLongOrNull()?.takeIf { it in range && it.toString() == text }

    fun int(text: String, range: IntRange): Int? = text.toIntOrNull()?.takeIf { it in range && it.toString() == text }

    fun day(text: String): Long? = long(text, 0L..ReminderLimits.MAX_DAY)

    fun ms(text: String): Long? = long(text, 0L..ReminderLimits.MAX_MS)

    fun minute(text: String): Int? = int(text, 0..MINUTE_MAX)

    fun slot(scheduleId: String, day: String, minute: String): DoseSlot? {
        val d = day(day)
        val m = minute(minute)
        return if (d != null && m != null && MedicationValidator.isUuid(scheduleId)) DoseSlot(scheduleId, d, m) else null
    }

    fun slotValid(slot: DoseSlot): Boolean = MedicationValidator.slotValid(slot) && slot.epochDay in 0L..ReminderLimits.MAX_DAY

    fun join(vararg fields: Any): String = fields.joinToString(SEP.toString())

    const val MINUTE_MAX: Int = 1439
}
