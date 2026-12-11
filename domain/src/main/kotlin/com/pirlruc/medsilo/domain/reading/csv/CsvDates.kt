package com.pirlruc.medsilo.domain.reading.csv

import java.time.LocalDateTime
import java.time.YearMonth

/** A timestamp whose numbers are read but whose day/month order is not yet applied. [iso] stamps are year first. */
internal class RawStamp(val iso: Boolean, val year: Int, val first: Int, val second: Int, val hour: Int, val minute: Int, val sec: Int) {
    /** A first number above 12 can only be a day. */
    fun provesDayFirst(): Boolean = !iso && first > MONTHS

    /** A second number above 12 can only be a day. */
    fun provesMonthFirst(): Boolean = !iso && second > MONTHS

    private companion object {
        const val MONTHS = 12
    }
}

/** Hand-written date and time reading: no locale, no `DateTimeFormatter`, so JVM and Android agree. */
internal object CsvDates {
    private const val MIN_YEAR = 1990
    private const val MAX_YEAR = 2100
    private const val MAX_MONTH = 12
    private const val MAX_FIELD_DIGITS = 2
    private const val YEAR_DIGITS = 4
    private const val MAX_HOUR = 23
    private const val MAX_MINUTE = 59
    private const val NOON = 12

    /** Reads [text] (`YYYY-MM-DD` or `A-B-YYYY`, separators `/ - .`, then `H:MM[:SS]` with optional English AM/PM), or null. */
    fun scan(text: String): RawStamp? {
        val trimmed = text.trim()
        val cut = trimmed.indexOfFirst { it == ' ' || it == 'T' }
        if (cut <= 0) return null
        val fields = dateFields(trimmed.substring(0, cut))
        val clock = clock(trimmed.substring(cut + 1).trim())
        return if (fields == null || clock == null) null else stamp(fields, clock)
    }

    private fun stamp(f: List<String>, clock: IntArray): RawStamp? {
        val iso = f[0].length == YEAR_DIGITS
        val short = if (iso) f.drop(1) else f.take(2)
        val yearText = if (iso) f[0] else f[2]
        if (yearText.length != YEAR_DIGITS || short.any { it.length > MAX_FIELD_DIGITS }) return null
        val year = yearText.toInt()
        val (a, b) = short.map { it.toInt() }
        return if (year in MIN_YEAR..MAX_YEAR) RawStamp(iso, year, a, b, clock[0], clock[1], clock[2]) else null
    }

    /** Three all-digit fields split by one consistent separator, each at most four digits. */
    private fun dateFields(date: String): List<String>? {
        val mark = date.firstOrNull { it == '/' || it == '-' || it == '.' } ?: return null
        val parts = date.split(mark)
        val shaped = parts.size == 3 && parts.all { it.isNotEmpty() && it.length <= YEAR_DIGITS && it.all { c -> c in '0'..'9' } }
        return if (shaped) parts else null
    }

    /** `[hour, minute, second]` in 24 h, or null. */
    private fun clock(time: String): IntArray? {
        val upper = time.uppercase()
        val meridiem = if (upper.endsWith("AM")) {
            'A'
        } else if (upper.endsWith("PM")) {
            'P'
        } else {
            ' '
        }
        val core = if (meridiem == ' ') upper else upper.dropLast(2).trim()
        val parts = core.split(':')
        val shaped = parts.size in 2..3 && parts.all { it.length in 1..MAX_FIELD_DIGITS && it.all { c -> c in '0'..'9' } }
        if (!shaped) return null
        val n = parts.map { it.toInt() }
        val hour = hour24(n[0], meridiem) ?: return null
        val sec = n.getOrElse(2) { 0 }
        return if (n[1] <= MAX_MINUTE && sec <= MAX_MINUTE) intArrayOf(hour, n[1], sec) else null
    }

    private fun hour24(hour: Int, meridiem: Char): Int? = when {
        meridiem == ' ' -> hour.takeIf { it <= MAX_HOUR }
        hour !in 1..NOON -> null
        else -> hour % NOON + if (meridiem == 'P') NOON else 0
    }

    /** The stamp as a local date-time under [order], or null when the date does not exist. */
    fun resolve(stamp: RawStamp, order: DateOrder?): LocalDateTime? {
        val (month, day) =
            when {
                stamp.iso -> stamp.first to stamp.second
                order == DateOrder.DAY_FIRST -> stamp.second to stamp.first
                order == DateOrder.MONTH_FIRST -> stamp.first to stamp.second
                else -> return null
            }
        val valid = month in 1..MAX_MONTH && day >= 1 && day <= YearMonth.of(stamp.year, month).lengthOfMonth()
        return if (valid) LocalDateTime.of(stamp.year, month, day, stamp.hour, stamp.minute, stamp.sec) else null
    }
}
