package com.pirlruc.medsilo.domain.reading.csv

import java.time.LocalDateTime
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class CsvDatesTest {
    private fun read(
        text: String,
        order: DateOrder? = null,
    ): LocalDateTime? = CsvDates.scan(text)?.let { CsvDates.resolve(it, order) }

    @Test
    fun isoNeedsNoOrder() {
        assertEquals(LocalDateTime.of(2026, 12, 1, 7, 30), read("2026-12-01 07:30"))
        assertEquals(LocalDateTime.of(2026, 12, 1, 7, 30, 15), read("2026-12-01T07:30:15"))
        assertEquals(LocalDateTime.of(2026, 1, 2, 7, 5), read("2026.1.2 7:05"))
    }

    @Test
    fun theOrderDecidesTheOtherForms() {
        assertEquals(LocalDateTime.of(2026, 2, 1, 7, 30), read("01/02/2026 07:30", DateOrder.DAY_FIRST))
        assertEquals(LocalDateTime.of(2026, 1, 2, 7, 30), read("01/02/2026 07:30", DateOrder.MONTH_FIRST))
        assertNull(read("01/02/2026 07:30"))
        assertEquals(LocalDateTime.of(2026, 12, 13, 7, 30), read("13-12-2026 07:30", DateOrder.DAY_FIRST))
        assertNull(read("13-12-2026 07:30", DateOrder.MONTH_FIRST))
    }

    @Test
    fun twelveHourClockIsEnglishOnly() {
        assertEquals(LocalDateTime.of(2026, 12, 1, 0, 30), read("2026-12-01 12:30 AM"))
        assertEquals(LocalDateTime.of(2026, 12, 1, 12, 30), read("2026-12-01 12:30 pm"))
        assertEquals(LocalDateTime.of(2026, 12, 1, 23, 59), read("2026-12-01 11:59PM"))
        assertNull(read("2026-12-01 13:30 PM"))
        assertNull(read("2026-12-01 0:30 AM"))
        assertNull(read("2026-12-01 7:30 a.m."))
        assertNull(read("2026-12-01 7:30 da manhã"))
    }

    @Test
    fun rejectsEverythingElse() {
        for (bad in listOf("", " ", "2026-12-01", "26-12-01 07:30", "01/02/26 07:30", "2026-13-01 07:30", "2026-02-30 07:30", "2026-12-01 24:00", "2026-12-01 07:60", "2026-12-01 07:30:61", "2026/12-01 07:30", "2026-12-01 07", "1899-12-01 07:30", "2101-12-01 07:30", "2026-12-01 07:30Z", "a-b-cdef 07:30", "12345-1-1 07:30", "2026-1234-1 07:30", "1/2/2026 07:30 PM x", "0-0-2026 07:30", "2026-00-10 07:30", "2026-01-00 07:30")) {
            assertNull(read(bad, DateOrder.DAY_FIRST), bad)
        }
    }

    @Test
    fun leapDaysFollowTheCalendar() {
        assertEquals(LocalDateTime.of(2028, 2, 29, 1, 0), read("2028-02-29 01:00"))
        assertNull(read("2026-02-29 01:00"))
    }
}
