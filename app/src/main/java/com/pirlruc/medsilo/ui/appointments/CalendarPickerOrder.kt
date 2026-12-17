package com.pirlruc.medsilo.ui.appointments

import java.text.Collator
import java.util.Locale

/**
 * The order the calendar picker shows [CalendarChoice]s in, so a calendar can be found by name in a long list: synced
 * accounts first, grouped by account name, then the calendars kept on this phone only; inside a group by display name.
 * Names compare by [locale]'s collation, ignoring case. The id breaks ties so the order never changes between reads.
 */
fun pickerOrder(calendars: List<CalendarChoice>, locale: Locale): List<CalendarChoice> {
    val collator = Collator.getInstance(locale).apply { strength = Collator.SECONDARY }
    val byText = Comparator<String> { a, b -> collator.compare(a, b) }
    return calendars.sortedWith(
        compareBy<CalendarChoice> { it.onPhoneOnly }
            .thenBy(byText) { it.accountName }
            .thenBy(byText) { it.displayName }
            .thenBy { it.id },
    )
}
