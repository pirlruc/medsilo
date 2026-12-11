package com.pirlruc.medsilo.domain.medication

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** A [slot] and the instant it resolves to in one zone. */
data class FireInstant(val slot: DoseSlot, val instantMs: Long)

/**
 * Expands floating wall-clock schedules into slots and instants. A slot is a local day plus a minute, so a zone change
 * never creates a second copy of it; only the instant it resolves to moves. Pure and total.
 */
object ScheduleExpander {
    /** Furthest ahead, in local days, [nextFires] looks. */
    const val HORIZON_DAYS: Int = 400

    private const val MINUTES_PER_HOUR = 60
    private const val MINUTES_PER_DAY = 1440
    private const val MAX_DAY = 2_000_000L
    private val ORDER = compareBy<FireInstant>({ it.instantMs }, { it.slot.scheduleId }, { it.slot.minute }, { it.slot.epochDay })
    private const val SLACK_DAYS = 2

    /** The slots of [rule] on local day [epochDay], in time order. Empty outside the date range or off the pattern. */
    fun slotsOn(rule: ScheduleRule, epochDay: Long): List<DoseSlot> {
        val inRange = epochDay >= rule.startDay && (rule.endDay == null || epochDay <= rule.endDay)
        return if (inRange &&
            appliesOn(rule.pattern, epochDay)
        ) {
            rule.timesMinutes.sorted().map { DoseSlot(rule.id, epochDay, it) }
        } else {
            emptyList()
        }
    }

    /**
     * The instant [slot] resolves to in [zone]. A time inside a spring-forward gap moves on by the length of the gap
     * (Lisbon 01:30 becomes 02:30). A time that occurs twice resolves to the earlier offset. When the whole local day
     * does not exist (Pacific/Apia, 2011-12-30) every slot of that day resolves to the transition instant.
     */
    fun resolve(slot: DoseSlot, zone: ZoneId): Long {
        val minute = slot.minute.coerceIn(0, MINUTES_PER_DAY - 1)
        val day = LocalDate.ofEpochDay(slot.epochDay.coerceIn(-MAX_DAY, MAX_DAY))
        val local = LocalDateTime.of(day, LocalTime.of(minute / MINUTES_PER_HOUR, minute % MINUTES_PER_HOUR))
        val transition = zone.rules.getTransition(local)
        if (transition != null && transition.isGap) {
            val shifted = local.plus(Duration.ofSeconds(transition.duration.seconds))
            if (shifted.toLocalDate() != local.toLocalDate()) return transition.instant.toEpochMilli()
        }
        return ZonedDateTime.of(local, zone).toInstant().toEpochMilli()
    }

    /** The local calendar day of [instantMs] in [zone], as an epoch day. */
    fun localDay(instantMs: Long, zone: ZoneId): Long = Instant.ofEpochMilli(instantMs).atZone(zone).toLocalDate().toEpochDay()

    /**
     * Every fire of [rules] with an instant in ([afterMs], [untilMs]] in [zone], ordered by instant then slot. Looks at
     * most [HORIZON_DAYS] local days past [afterMs].
     */
    fun fires(rules: List<ScheduleRule>, afterMs: Long, untilMs: Long, zone: ZoneId): List<FireInstant> {
        if (untilMs <= afterMs || rules.isEmpty()) return emptyList()
        val first = localDay(afterMs, zone) - SLACK_DAYS
        val last = minOf(localDay(untilMs, zone) + SLACK_DAYS, first + HORIZON_DAYS + 2 * SLACK_DAYS)
        val out = ArrayList<FireInstant>()
        for (day in first..last) {
            for (rule in rules) {
                for (slot in slotsOn(rule, day)) {
                    val at = resolve(slot, zone)
                    if (at > afterMs && at <= untilMs) out += FireInstant(slot, at)
                }
            }
        }
        return out.sortedWith(ORDER)
    }

    /**
     * The first [limit] fires of [rules] strictly after [afterMs] in [zone], ordered by instant. Stops two local days
     * after it has [limit] candidates, so a long schedule list is not expanded for the whole horizon.
     */
    fun nextFires(rules: List<ScheduleRule>, afterMs: Long, zone: ZoneId, limit: Int): List<FireInstant> {
        if (limit <= 0 || rules.isEmpty()) return emptyList()
        val first = localDay(afterMs, zone) - SLACK_DAYS
        val out = ArrayList<FireInstant>()
        var stopDay = first + HORIZON_DAYS + 2 * SLACK_DAYS
        var day = first
        while (day <= stopDay) {
            for (rule in rules) {
                for (slot in slotsOn(rule, day)) {
                    val at = resolve(slot, zone)
                    if (at > afterMs) out += FireInstant(slot, at)
                }
            }
            if (out.size >= limit && stopDay > day + SLACK_DAYS) stopDay = day + SLACK_DAYS
            day++
        }
        return out.sortedWith(ORDER).take(limit)
    }

    private fun appliesOn(pattern: SchedulePattern, epochDay: Long): Boolean = when (pattern) {
        SchedulePattern.Daily -> true
        is SchedulePattern.Weekdays -> LocalDate.ofEpochDay(epochDay).dayOfWeek in pattern.days
        is SchedulePattern.EveryNDays -> pattern.n > 0 && Math.floorMod(epochDay - pattern.anchorEpochDay, pattern.n.toLong()) == 0L
    }
}
