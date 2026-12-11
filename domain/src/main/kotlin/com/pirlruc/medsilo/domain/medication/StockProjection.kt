package com.pirlruc.medsilo.domain.medication

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.ZoneId

/** The latest counted stock and the changes made after it. */
data class StockBaseline(val units: BigDecimal, val atMs: Long, val later: List<StockEvent>)

/** How far the stock of one medicine goes when only the schedule consumes it. */
sealed interface Projection {
    /** The last dose that is fully covered is on [lastCoveredDay]; [remaining] is what is left after it (below one dose). */
    data class Runs(val lastCoveredDay: Long, val remaining: BigDecimal) : Projection

    /** Every schedule ends first; [remaining] is left over. */
    data class EndsFirst(val remaining: BigDecimal) : Projection

    /** Nothing in the next [StockProjection.HORIZON_DAYS] days uses the stock up. */
    data object BeyondHorizon : Projection

    /** The stock does not cover even the first dose after the count. */
    data object Empty : Projection

    /** No dose falls after the count. */
    data object NoDoses : Projection
}

/**
 * Walks the scheduled doses after a stock count and subtracts each dose size in order. It never reads the dose log:
 * a skipped or unrecorded dose changes nothing, so the answer depends only on the count, the stock events and the
 * schedules. Arithmetic is exact [BigDecimal] addition and subtraction; there is no division, so nothing is rounded
 * inside the walk. A dose that cannot be covered in full ends the stock (no part doses).
 */
object StockProjection {
    /** Longest the walk runs, in local days (ten years). */
    const val HORIZON_DAYS: Int = 3650

    /** The latest [StockEventKind.BASELINE] of [events] (ties go to the larger id) with the non-baseline events from then on. */
    fun baseline(events: List<StockEvent>): StockBaseline? {
        val latest = events.filter { it.kind == StockEventKind.BASELINE }.maxWithOrNull(compareBy({ it.atMs }, { it.id })) ?: return null
        val later = events.filter {
            it.kind != StockEventKind.BASELINE && it.atMs >= latest.atMs
        }.sortedWith(compareBy({ it.atMs }, { it.id }))
        return StockBaseline(latest.units, latest.atMs, later)
    }

    /** Projects [baseline] against [schedules] in [zone]. */
    fun project(baseline: StockBaseline, schedules: List<DoseSchedule>, zone: ZoneId): Projection {
        if (schedules.isEmpty()) return Projection.NoDoses
        val doses = schedules.associate { it.id to it.doseUnits }
        val rules = schedules.map { it.rule() }
        val first = ScheduleExpander.localDay(baseline.atMs, zone) - 1
        val ends = rules.map { it.endDay }
        val lastDay = if (ends.isNotEmpty() && ends.all { it != null }) ends.maxOf { it!! } else null
        val horizon = first + HORIZON_DAYS
        val walk = Walk(baseline, doses)
        var day = first
        var result: Projection? = null
        while (result == null && day <= minOf(horizon, lastDay ?: horizon)) {
            val fires = rules.flatMap { r -> ScheduleExpander.slotsOn(r, day) }.map { FireInstant(it, ScheduleExpander.resolve(it, zone)) }
            result = walk.consume(fires.sortedWith(compareBy({ it.instantMs }, { it.slot.scheduleId }, { it.slot.minute })))
            day++
        }
        return result ?: if (lastDay != null && lastDay <= horizon) walk.ended() else Projection.BeyondHorizon
    }

    private class Walk(baseline: StockBaseline, private val doses: Map<String, BigDecimal>) {
        private val start = baseline.atMs
        private var stock = baseline.units
        private var last: Long? = null
        private val events = ArrayDeque(baseline.later)

        fun consume(fires: List<FireInstant>): Projection? {
            for (fire in fires.filter { it.instantMs > start }) {
                while (events.isNotEmpty() && events.first().atMs <= fire.instantMs) apply(events.removeFirst())
                val dose = doses.getValue(fire.slot.scheduleId)
                if (stock < dose) return last?.let { Projection.Runs(it, stock) } ?: Projection.Empty
                stock -= dose
                last = fire.slot.epochDay
            }
            return null
        }

        fun ended(): Projection = if (last == null) Projection.NoDoses else Projection.EndsFirst(stock)

        private fun apply(event: StockEvent) {
            stock = (stock + event.units).max(BigDecimal.ZERO)
        }
    }
}

/** The refill estimate for one medicine. */
sealed interface RefillEstimate {
    /**
     * Stock covers doses up to [runOutDay], the day of the last fully covered dose (after it less than one dose is left,
     * [remainingUnits]). [daysLeft] counts local days from today and is never negative. [refillDay] is [runOutDay]
     * minus the lead days. [baselineAtMs] ties the estimate to the count it came from.
     */
    data class Lasts(val runOutDay: Long, val daysLeft: Int, val remainingUnits: BigDecimal, val refillDay: Long, val baselineAtMs: Long) :
        RefillEstimate

    /** Nothing in the next ten years uses the stock up; no reminder. */
    data object BeyondHorizon : RefillEstimate

    /** All schedules end before the stock runs out; no reminder. */
    data object EndsBeforeStockRuns : RefillEstimate

    /** No scheduled dose falls after the count. */
    data object NoActiveSchedule : RefillEstimate

    /** As-needed (PRN) medicine: no estimate. */
    data object AsNeeded : RefillEstimate

    /** The counted stock is already below one dose. */
    data object AlreadyEmpty : RefillEstimate

    /** No stock count yet. */
    data object NoStock : RefillEstimate
}

/** Refill date and reminder instant from stock, dose size and schedule only. Not medical advice. */
object RefillMath {
    /** Hour of the local day the refill reminder fires at. */
    const val REMINDER_HOUR: Int = 9

    /** Decimal places shown for stock units; half-up. */
    const val DISPLAY_SCALE: Int = 3

    private const val MINUTES_PER_HOUR = 60

    /** The estimate for [medication] at [nowMs] in [zone]. Schedules of other medicines are ignored. */
    fun estimate(
        medication: Medication,
        schedules: List<DoseSchedule>,
        events: List<StockEvent>,
        nowMs: Long,
        zone: ZoneId,
    ): RefillEstimate {
        if (medication.asNeeded) return RefillEstimate.AsNeeded
        val baseline = StockProjection.baseline(events.filter { it.medicationId == medication.id }) ?: return RefillEstimate.NoStock
        val mine = schedules.filter { it.medicationId == medication.id }
        return when (val p = StockProjection.project(baseline, mine, zone)) {
            is Projection.Runs -> {
                val today = ScheduleExpander.localDay(nowMs, zone)
                val left = (p.lastCoveredDay - today).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
                RefillEstimate.Lasts(
                    p.lastCoveredDay,
                    left,
                    p.remaining.setScale(DISPLAY_SCALE, RoundingMode.HALF_UP),
                    p.lastCoveredDay - medication.refillLeadDays,
                    baseline.atMs,
                )
            }
            is Projection.EndsFirst -> RefillEstimate.EndsBeforeStockRuns
            Projection.BeyondHorizon -> RefillEstimate.BeyondHorizon
            Projection.Empty -> RefillEstimate.AlreadyEmpty
            Projection.NoDoses -> RefillEstimate.NoActiveSchedule
        }
    }

    /**
     * When the refill reminder fires: [REMINDER_HOUR]:00 local on the refill day. When that is not after the count it
     * came from, the first such time after the count. It never depends on the current time, so the same baseline
     * always gives the same instant and the reminder is sent once per baseline.
     */
    fun refillInstantMs(estimate: RefillEstimate.Lasts, zone: ZoneId): Long {
        fun at(day: Long) = ScheduleExpander.resolve(DoseSlot("", day, REMINDER_HOUR * MINUTES_PER_HOUR), zone)
        val planned = at(estimate.refillDay)
        if (planned > estimate.baselineAtMs) return planned
        var day = ScheduleExpander.localDay(estimate.baselineAtMs, zone)
        while (at(day) <= estimate.baselineAtMs) day++
        return at(day)
    }
}
