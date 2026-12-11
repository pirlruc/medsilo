package com.pirlruc.medsilo.ui.imports

import com.pirlruc.medsilo.data.health.HealthReadResult
import com.pirlruc.medsilo.domain.lab.AnalyteCatalogue
import com.pirlruc.medsilo.domain.reading.ReadingDraft
import com.pirlruc.medsilo.domain.reading.ReadingIssue
import com.pirlruc.medsilo.domain.reading.ReadingKind
import com.pirlruc.medsilo.domain.reading.ReadingSource
import com.pirlruc.medsilo.domain.reading.ReadingTime
import com.pirlruc.medsilo.domain.reading.ReadingValidator
import com.pirlruc.medsilo.domain.reading.csv.CsvFormat
import com.pirlruc.medsilo.domain.reading.csv.CsvParseResult
import com.pirlruc.medsilo.domain.reading.csv.SkipReason
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/** The checked drafts of one import and the preview that describes them. */
class Prepared(val drafts: List<ReadingDraft>, val summary: ImportSummary)

/**
 * Turns parsed rows or Health Connect samples into checked drafts. Every draft is checked as the repository will check
 * it; a draft with any issue is counted as skipped and never reaches the save (all-or-nothing on the repository side).
 * Pure, so it runs on the CPU dispatcher and is tested without Android.
 */
object ImportPrep {
    /** Most sample rows in the preview. */
    const val SAMPLES: Int = 10

    /** Reasons listed under the skipped count. */
    const val TOP_REASONS: Int = 3

    /** Rows asked from Health Connect per import; the validator's cap. */
    const val HEALTH_LIMIT: Int = ReadingValidator.MAX_IMPORT_ROWS

    private const val SINCE_LAST_FLOOR_DAYS = 90L
    private const val SINCE_LAST_DEFAULT_DAYS = 30L
    private val catalogue = AnalyteCatalogue.default

    /** The drafts of a parsed CSV, with local times read in [zone]. When the file still needs choices, nothing is read. */
    fun csv(parsed: CsvParseResult.Parsed, zone: ZoneId, now: Instant): Prepared {
        val source = if (parsed.format == CsvFormat.LIBREVIEW) ReadingSource.CSV_LIBREVIEW else ReadingSource.CSV_METER
        val drafts = parsed.rows.map { row ->
            val at = ReadingTime.resolve(row.local, zone)
            ReadingDraft(
                ReadingKind.GLUCOSE,
                at.measuredAt,
                at.zoneOffsetSec,
                row.value,
                null,
                row.unit.symbol,
                row.context,
                row.sourceKeyBase,
            )
        }
        val fileSkips = parsed.skipped.groupingBy { reasonFor(it.reason) }.eachCount()
        val base = Base(source, ReadingKind.GLUCOSE, fileSkips, parsed.skippedTotal, truncated = false, zone = zone.id)
        return checked(base, drafts, now).let { prepared ->
            val summary = prepared.summary.copy(needs = parsed.needs, unit = parsed.unit, dateOrder = parsed.dateOrder)
            Prepared(prepared.drafts, summary)
        }
    }

    /** The drafts of one Health Connect read of [kind]; [samples] already carry their own offsets. */
    fun health(kind: ReadingKind, samples: HealthReadResult.Samples, zone: ZoneId, now: Instant): Prepared {
        val unusable = if (samples.skipped > 0) mapOf(ImportSkip.NOT_USABLE to samples.skipped) else emptyMap()
        val base = Base(ReadingSource.HEALTH_CONNECT, kind, unusable, samples.skipped, samples.truncated, zone.id)
        return checked(base, samples.drafts, now)
    }

    /** Where a Health Connect read of [window] starts, given the newest reading already imported from it. Always before [now]. */
    fun healthFrom(window: HealthWindow, now: Instant, last: Instant?): Instant {
        val floor = now.minus(Duration.ofDays(SINCE_LAST_FLOOR_DAYS))
        val from = when (val days = window.days) {
            null -> last?.minus(Duration.ofDays(1))?.let { maxOf(it, floor) } ?: now.minus(Duration.ofDays(SINCE_LAST_DEFAULT_DAYS))
            else -> now.minus(Duration.ofDays(days))
        }
        return if (from.isBefore(now)) from else now.minus(Duration.ofDays(1))
    }

    private class Base(
        val source: ReadingSource,
        val kind: ReadingKind,
        val skips: Map<ImportSkip, Int>,
        val skipped: Int,
        val truncated: Boolean,
        val zone: String,
    )

    private fun checked(base: Base, drafts: List<ReadingDraft>, now: Instant): Prepared {
        val skips = base.skips.toMutableMap()
        val valid = ArrayList<ReadingDraft>(drafts.size)
        for (draft in drafts) {
            val clean = ReadingValidator.clean(draft)
            val issues = ReadingValidator.checkImported(clean, now, catalogue)
            if (issues.isEmpty()) valid += clean else skips.merge(reasonFor(issues), 1, Int::plus)
        }
        val skipped = base.skipped + (drafts.size - valid.size)
        val ordered = valid.sortedBy { it.measuredAt }
        val summary = ImportSummary(
            source = base.source,
            kind = base.kind,
            count = valid.size,
            from = ordered.firstOrNull()?.measuredAt,
            to = ordered.lastOrNull()?.measuredAt,
            skipped = skipped,
            reasons = skips.map { (reason, count) -> SkipCount(reason, count) }
                .sortedWith(compareByDescending<SkipCount> { it.count }.thenBy { it.reason.ordinal })
                .take(TOP_REASONS),
            needs = emptySet(),
            unit = null,
            dateOrder = null,
            zone = base.zone,
            samples = ordered.take(SAMPLES).map { SampleRow(it.measuredAt, it.zoneOffsetSec, it.value, it.value2, it.unit, it.context) },
            truncated = base.truncated,
        )
        return Prepared(valid, summary)
    }

    /** The reason a draft with [issues] is shown under. */
    fun reasonFor(issues: Set<ReadingIssue>): ImportSkip = when {
        ReadingIssue.TIME_IN_FUTURE in issues -> ImportSkip.FUTURE_TIME
        ReadingIssue.VALUE_IMPLAUSIBLE in issues -> ImportSkip.IMPLAUSIBLE
        else -> ImportSkip.CHECK_FAILED
    }

    /** The reason a CSV line is shown under. */
    fun reasonFor(reason: SkipReason): ImportSkip = when (reason) {
        SkipReason.NO_VALUE -> ImportSkip.NO_VALUE
        SkipReason.OUT_OF_METER_RANGE -> ImportSkip.OUT_OF_METER_RANGE
        SkipReason.BAD_NUMBER -> ImportSkip.BAD_NUMBER
        SkipReason.AMBIGUOUS_NUMBER -> ImportSkip.AMBIGUOUS_NUMBER
        SkipReason.BAD_DATE -> ImportSkip.BAD_DATE
        SkipReason.IMPLAUSIBLE -> ImportSkip.IMPLAUSIBLE
        SkipReason.RECORD_TYPE_IGNORED -> ImportSkip.RECORD_TYPE_IGNORED
        SkipReason.SHORT_ROW -> ImportSkip.SHORT_ROW
        SkipReason.BAD_UNIT -> ImportSkip.BAD_UNIT
    }
}
