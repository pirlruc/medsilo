package com.pirlruc.medsilo.ui.appointments

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

/** The picker's order: synced accounts first and grouped, phone-only calendars last, names by collation. Synthetic names only. */
class CalendarPickerOrderTest {
    private fun choice(id: Long, name: String, account: String, phoneOnly: Boolean = false) = CalendarChoice(id, name, account, phoneOnly, "fp-$id")

    private fun order(vararg calendars: CalendarChoice, locale: Locale = Locale.UK) = pickerOrder(calendars.toList(), locale).map { it.id }

    @Test
    fun syncedAccountsComeFirstGroupedByAccountThenPhoneOnly() {
        val ids = order(
            choice(1, "Alpha", "phone", phoneOnly = true),
            choice(2, "Work", "b@example.invalid"),
            choice(3, "Home", "a@example.invalid"),
            choice(4, "Alpha", "b@example.invalid"),
            choice(5, "Zulu", "a@example.invalid"),
        )
        assertEquals(listOf(3L, 5L, 4L, 2L, 1L), ids)
    }

    @Test
    fun namesIgnoreCaseAndSortAccentsWithTheirLetter() {
        val ids = order(
            choice(1, "beta", "a@example.invalid"),
            choice(2, "Árvore", "a@example.invalid"),
            choice(3, "alfa", "a@example.invalid"),
            choice(4, "Bolo", "a@example.invalid"),
            locale = Locale.forLanguageTag("pt-PT"),
        )
        assertEquals(listOf(3L, 2L, 1L, 4L), ids)
    }

    @Test
    fun theSameNameInOneAccountKeepsTheIdOrder() {
        assertEquals(listOf(2L, 8L), order(choice(8, "Same", "a@example.invalid"), choice(2, "same", "a@example.invalid")))
    }

    @Test
    fun anEmptyListStaysEmpty() {
        assertEquals(emptyList<Long>(), order())
    }
}
