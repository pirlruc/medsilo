package com.pirlruc.medsilo.domain.reminder

import com.pirlruc.medsilo.domain.medication.DoseSlot
import com.pirlruc.medsilo.domain.medication.MedicationValidator
import com.pirlruc.medsilo.domain.medication.SchedulePattern
import com.pirlruc.medsilo.domain.medication.ScheduleRule
import java.time.DayOfWeek

/**
 * Text codec for `rem.rules.v1`: per person a random alias and the registry person id, schedule rules, refill instants and early slots.
 *
 * ```
 * rem.rules.v1
 * P|<alias>|<personId>
 * S|<scheduleId>|<medicationId>|<pattern>|<startDay>|<endDay or ->|<minutes,comma>
 * R|<medicationId>|<instantMs>
 * E|<scheduleId>|<epochDay>|<minute>
 * ```
 * A pattern is `D`, `W<mask>` (bit 0 Monday to bit 6 Sunday) or `N<n>:<anchorDay>`. [decode] never throws: a bad line is
 * skipped and counted, and text with another header is [CodecResult.Unreadable]. [encode] writes only values [decode]
 * accepts, so a decoded value encodes to text that decodes to the same value.
 */
object RulesCodec {
    /** The header line, which carries the format version. */
    const val HEADER: String = "rem.rules.v1"

    private const val MASK_ALL = 127
    private const val NONE = "-"

    /** The text for [rules]. Values that [decode] would reject are left out. */
    fun encode(rules: ReminderRules): String {
        val out = StringBuilder(HEADER).append('\n')
        for (person in rules.persons.filter {
            Alias.isValid(it.alias) && Alias.personIdValid(it.personId)
        }.distinctBy { it.alias }.take(ReminderLimits.MAX_PERSONS)) {
            out.append(Wire.join("P", person.alias, person.personId)).append('\n')
            person.schedules.filter(::ruleOk).distinctBy { it.id }.take(ReminderLimits.MAX_SCHEDULES).forEach {
                out.append(scheduleLine(it)).append('\n')
            }
            person.refills.filter(::refillOk).distinct().take(ReminderLimits.MAX_REFILLS).forEach {
                out.append(Wire.join("R", it.medicationId, it.instantMs)).append('\n')
            }
            person.early.filter(Wire::slotValid).sortedWith(compareBy({ it.scheduleId }, { it.epochDay }, { it.minute }))
                .take(ReminderLimits.MAX_EARLY).forEach { out.append(Wire.join("E", it.scheduleId, it.epochDay, it.minute)).append('\n') }
        }
        return out.toString()
    }

    /** Reads [text]; null or blank text is an empty set of rules. */
    fun decode(text: String?): CodecResult<ReminderRules> = when (val rows = Wire.rows(text, HEADER)) {
        Wire.Rows.Missing -> CodecResult.Ok(ReminderRules(emptyList()), 0)
        Wire.Rows.Bad -> CodecResult.Unreadable
        is Wire.Rows.Found -> build(rows.rows)
    }

    private fun build(rows: List<List<String>>): CodecResult<ReminderRules> {
        val people = LinkedHashMap<String, Person>()
        var current: Person? = null
        var skipped = 0
        for (row in rows) {
            val person = current
            if (row[0] == "P") {
                current = person(row, people)
                if (current == null) skipped++
            } else if (person == null || !add(person, row)) {
                skipped++
            }
        }
        val persons = people.map { (alias, p) -> PersonRules(alias, p.personId, p.schedules.values.toList(), p.refills.toList(), p.early) }
        return CodecResult.Ok(ReminderRules(persons), skipped)
    }

    private fun person(row: List<String>, people: MutableMap<String, Person>): Person? {
        val alias = row.getOrNull(1)
        val personId = row.getOrNull(2)
        val fresh = row.size == 3 &&
            alias != null &&
            personId != null &&
            Alias.isValid(alias) &&
            Alias.personIdValid(personId) &&
            alias !in people &&
            people.size < ReminderLimits.MAX_PERSONS
        return if (fresh) Person(personId).also { people[alias] = it } else null
    }

    private fun add(person: Person, row: List<String>): Boolean = when (row[0]) {
        "S" ->
            parseSchedule(row)?.takeIf { person.schedules.size < ReminderLimits.MAX_SCHEDULES && it.id !in person.schedules }
                ?.let {
                    person.schedules[it.id] = it
                    true
                } == true
        "R" -> parseRefill(row)?.takeIf { person.refills.size < ReminderLimits.MAX_REFILLS }?.let { person.refills.add(it) } == true
        "E" -> parseEarly(row)?.takeIf { person.early.size < ReminderLimits.MAX_EARLY }?.let { person.early.add(it) } == true
        else -> false
    }

    private fun parseSchedule(row: List<String>): ScheduleRule? {
        if (row.size != SCHEDULE_FIELDS) return null
        val start = Wire.day(row[IDX_START])
        val end = if (row[IDX_END] == NONE) null else Wire.day(row[IDX_END])
        val times = row[IDX_TIMES].split(',').map { Wire.minute(it) }
        val pattern = parsePattern(row[IDX_PATTERN])
        if (start == null || (end == null && row[IDX_END] != NONE) || pattern == null || times.any { it == null }) return null
        val rule = ScheduleRule(row[1], row[2], times.filterNotNull(), pattern, start, end)
        return rule.takeIf(::ruleOk)
    }

    private fun parseRefill(row: List<String>): RefillInstant? {
        val at = row.getOrNull(2)?.let(Wire::ms)
        return if (row.size == REFILL_FIELDS && at != null) RefillInstant(row[1], at).takeIf(::refillOk) else null
    }

    private fun parseEarly(row: List<String>): DoseSlot? = if (row.size ==
        EARLY_FIELDS
    ) {
        Wire.slot(row[1], row[2], row[IDX_EARLY_MINUTE])
    } else {
        null
    }

    private fun parsePattern(text: String): SchedulePattern? = when {
        text == "D" -> SchedulePattern.Daily
        text.startsWith("W") -> Wire.int(text.drop(1), 1..MASK_ALL)?.let { SchedulePattern.Weekdays(days(it)) }
        text.startsWith("N") -> {
            val parts = text.drop(1).split(':')
            val n = parts.getOrNull(0)?.let { Wire.int(it, MedicationValidator.EVERY_N_RANGE) }
            val anchor = parts.getOrNull(1)?.let(Wire::day)
            if (parts.size == 2 && n != null && anchor != null) SchedulePattern.EveryNDays(n, anchor) else null
        }
        else -> null
    }

    private fun scheduleLine(rule: ScheduleRule): String = Wire.join(
        "S",
        rule.id,
        rule.medicationId,
        patternText(rule.pattern),
        rule.startDay,
        rule.endDay ?: NONE,
        rule.timesMinutes.joinToString(","),
    )

    private fun patternText(pattern: SchedulePattern): String = when (pattern) {
        SchedulePattern.Daily -> "D"
        is SchedulePattern.Weekdays -> "W${pattern.days.sumOf { 1 shl (it.value - 1) }}"
        is SchedulePattern.EveryNDays -> "N${pattern.n}:${pattern.anchorEpochDay}"
    }

    private fun days(mask: Int): Set<DayOfWeek> = DayOfWeek.entries.filter { mask and (1 shl (it.value - 1)) != 0 }.toSet()

    private fun ruleOk(rule: ScheduleRule): Boolean {
        val inRange = rule.startDay in 0L..ReminderLimits.MAX_DAY && (rule.endDay == null || rule.endDay in 0L..ReminderLimits.MAX_DAY)
        val anchorOk = (rule.pattern as? SchedulePattern.EveryNDays)?.anchorEpochDay?.let { it in 0L..ReminderLimits.MAX_DAY } ?: true
        return inRange && anchorOk && MedicationValidator.check(rule).isEmpty()
    }

    private fun refillOk(r: RefillInstant): Boolean = MedicationValidator.isUuid(r.medicationId) && r.instantMs in 0L..ReminderLimits.MAX_MS

    private class Person(val personId: String) {
        val schedules = LinkedHashMap<String, ScheduleRule>()
        val refills = LinkedHashSet<RefillInstant>()
        val early = LinkedHashSet<DoseSlot>()
    }

    private const val SCHEDULE_FIELDS = 7
    private const val IDX_PATTERN = 3
    private const val IDX_START = 4
    private const val IDX_END = 5
    private const val IDX_TIMES = 6
    private const val REFILL_FIELDS = 3
    private const val EARLY_FIELDS = 4
    private const val IDX_EARLY_MINUTE = 3
}
