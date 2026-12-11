package com.pirlruc.medsilo.domain.chart

import java.time.LocalDate

/**
 * Tick days for a date axis, on local calendar days, so a daylight-saving change or a year boundary can never move a
 * tick: days (1, 2, 7, 14), months (1, 3, 6), then years (1, 2, 5, 10, 20, 50, ...). Total.
 */
object TimeAxis {
    private const val LIMIT_DAYS = 100_000_000L
    private const val MONDAY_OFFSET = 3L
    private val DAY_STEPS = listOf(1, 2, 7, 14)
    private val MONTH_STEPS = listOf(1, 3, 6)
    private val YEAR_MANTISSAS = listOf(1L, 2L, 5L)

    private enum class Grain { DAY, MONTH, YEAR }

    private data class Step(val grain: Grain, val size: Long)

    /**
     * The epoch days, ascending, of the ticks inside [minDay]..[maxDay] (either order), using the smallest step of the
     * ladder that gives at most [maxTicks]. Weeks and fortnights start on Mondays, months on the 1st, quarters and
     * half years on January/April/July/October and January/July 1st, years on January 1st. Never empty for a
     * non-empty range when [maxTicks] is at least 1: it falls back to [minDay].
     */
    fun ticks(minDay: Long, maxDay: Long, maxTicks: Int): List<Long> {
        val lo = minOf(minDay, maxDay).coerceIn(-LIMIT_DAYS, LIMIT_DAYS)
        val hi = maxOf(minDay, maxDay).coerceIn(-LIMIT_DAYS, LIMIT_DAYS)
        if (maxTicks < 1) return emptyList()
        for (step in steps()) {
            val found = within(step, lo, hi, maxTicks)
            if (!found.isNullOrEmpty()) return found
        }
        return listOf(lo)
    }

    private fun steps(): Sequence<Step> = sequence {
        DAY_STEPS.forEach { yield(Step(Grain.DAY, it.toLong())) }
        MONTH_STEPS.forEach { yield(Step(Grain.MONTH, it.toLong())) }
        var scale = 1L
        while (scale <= LIMIT_DAYS) {
            YEAR_MANTISSAS.forEach { yield(Step(Grain.YEAR, it * scale)) }
            scale *= 10
        }
    }

    /** The ticks of [step] in [lo]..[hi], or null when there are more than [maxTicks]. */
    private fun within(step: Step, lo: Long, hi: Long, maxTicks: Int): List<Long>? {
        val out = ArrayList<Long>()
        var index = firstIndex(step, lo)
        while (true) {
            val day = dayOf(step, index)
            if (day > hi) return out
            if (day >= lo) out += day
            if (out.size > maxTicks) return null
            index += step.size
        }
    }

    /** The index (day, month number or year) of the first tick at or after [day]. */
    private fun firstIndex(step: Step, day: Long): Long = when (step.grain) {
        Grain.DAY -> alignUp(day + MONDAY_OFFSET, step.size) - MONDAY_OFFSET
        Grain.MONTH -> {
            val date = LocalDate.ofEpochDay(day)
            val month = date.year * 12L + date.monthValue - 1
            alignUp(if (date.dayOfMonth == 1) month else month + 1, step.size)
        }
        Grain.YEAR -> {
            val date = LocalDate.ofEpochDay(day)
            alignUp(if (date.dayOfYear == 1) date.year.toLong() else date.year + 1L, step.size)
        }
    }

    private fun dayOf(step: Step, index: Long): Long = when (step.grain) {
        Grain.DAY -> index
        Grain.MONTH -> LocalDate.of(Math.floorDiv(index, 12L).toInt(), Math.floorMod(index, 12L).toInt() + 1, 1).toEpochDay()
        Grain.YEAR -> LocalDate.of(index.toInt(), 1, 1).toEpochDay()
    }

    private fun alignUp(value: Long, size: Long): Long = Math.floorDiv(value + size - 1, size) * size
}
