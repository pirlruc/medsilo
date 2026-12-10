package com.pirlruc.medsilo.domain.lab

import java.math.BigDecimal

/** How a printed value relates to its number: `<5` is [LT]. [symbol] is the stored text. */
enum class Comparator(val symbol: String) {
    NONE(""),
    LT("<"),
    LE("<="),
    GT(">"),
    GE(">="),
    ;

    companion object {
        /** The comparator stored as [symbol], or null for text this build does not know. */
        fun fromSymbol(symbol: String): Comparator? = entries.firstOrNull { it.symbol == symbol }
    }
}

/**
 * The reference range the lab printed next to a result. A bound is null when the range is one-sided;
 * [lowOpen] and [highOpen] say whether the bound itself is outside the range. [printed] is the text as read.
 */
data class ReferenceRange(val low: BigDecimal?, val high: BigDecimal?, val lowOpen: Boolean, val highOpen: Boolean, val printed: String)

/** One confirmed result row. [value] and [unit] are stored exactly as confirmed; nothing derived is stored. */
data class LabResult(
    val id: String,
    val recordId: String,
    val attachmentId: String?,
    val sortOrder: Int,
    val analyteId: String?,
    val rawName: String,
    val comparator: Comparator,
    val value: BigDecimal,
    val unit: String,
    val reference: ReferenceRange?,
)

/** A row being edited, with every field as text the person typed. Decimals use `.`; see [LabResultValidator]. */
data class LabResultDraft(
    val analyteId: String?,
    val rawName: String,
    val comparator: Comparator,
    val value: String,
    val unit: String,
    val referenceLow: String?,
    val referenceHigh: String?,
    val referenceLowOpen: Boolean = false,
    val referenceHighOpen: Boolean = false,
)

/** What is wrong with a draft. */
enum class LabIssue {
    NAME_BLANK,
    NAME_TOO_LONG,
    VALUE_INVALID,
    UNIT_TOO_LONG,
    RANGE_INVERTED,
    RANGE_INVALID,
    ANALYTE_UNKNOWN,
    TOO_MANY_ROWS,
}

/** Where the lab's printed range puts a result. Never a diagnosis: it only repeats the lab's own range. */
enum class LabFlag {
    BELOW_PRINTED_RANGE,
    ABOVE_PRINTED_RANGE,
    WITHIN_PRINTED_RANGE,
    ;

    companion object {
        /** The flag of [result] against its own printed range, or null when it is not decidable. */
        fun of(result: LabResult): LabFlag? = of(result.value, result.comparator, result.reference)

        /**
         * Compares the values a printed [comparator] and [value] allow (`<5` allows everything below 5) with
         * [reference]. Returns a flag only when every allowed value falls on the same side; otherwise null. Open and
         * closed bounds are honoured. The reference is never converted and no age or sex rule is applied.
         */
        fun of(value: BigDecimal, comparator: Comparator, reference: ReferenceRange?): LabFlag? {
            if (reference == null || (reference.low == null && reference.high == null)) return null
            val set = ValueSet.of(value, comparator)
            return when {
                reference.low != null && set.isBelow(reference.low, reference.lowOpen) -> BELOW_PRINTED_RANGE
                reference.high != null && set.isAbove(reference.high, reference.highOpen) -> ABOVE_PRINTED_RANGE
                set.isInside(reference) -> WITHIN_PRINTED_RANGE
                else -> null
            }
        }
    }
}

/** The interval of numbers a comparator and value stand for; a null end is unbounded. */
private class ValueSet(val lo: BigDecimal?, val loIncl: Boolean, val hi: BigDecimal?, val hiIncl: Boolean) {
    /** True when every member lies below [low], or on it when [lowOpen] excludes it. */
    fun isBelow(low: BigDecimal, lowOpen: Boolean): Boolean {
        val top = hi ?: return false
        val order = top.compareTo(low)
        return order < 0 || (order == 0 && (!hiIncl || lowOpen))
    }

    /** True when every member lies above [high], or on it when [highOpen] excludes it. */
    fun isAbove(high: BigDecimal, highOpen: Boolean): Boolean {
        val bottom = lo ?: return false
        val order = bottom.compareTo(high)
        return order > 0 || (order == 0 && (!loIncl || highOpen))
    }

    /** True when every member satisfies both bounds of [reference]. */
    fun isInside(reference: ReferenceRange): Boolean = lowOk(reference) && highOk(reference)

    private fun lowOk(reference: ReferenceRange): Boolean {
        val low = reference.low ?: return true
        val bottom = lo ?: return false
        val order = bottom.compareTo(low)
        return order > 0 || (order == 0 && (!reference.lowOpen || !loIncl))
    }

    private fun highOk(reference: ReferenceRange): Boolean {
        val high = reference.high ?: return true
        val top = hi ?: return false
        val order = top.compareTo(high)
        return order < 0 || (order == 0 && (!reference.highOpen || !hiIncl))
    }

    companion object {
        fun of(value: BigDecimal, comparator: Comparator): ValueSet = when (comparator) {
            Comparator.NONE -> ValueSet(value, true, value, true)
            Comparator.LT -> ValueSet(null, false, value, false)
            Comparator.LE -> ValueSet(null, false, value, true)
            Comparator.GT -> ValueSet(value, false, null, false)
            Comparator.GE -> ValueSet(value, true, null, false)
        }
    }
}
