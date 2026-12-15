package com.pirlruc.medsilo.domain.appointment

import io.kotest.property.Arb
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.map
import io.kotest.property.checkAll
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class AppointmentBucketsTest {
    private val now = Instant.parse("2026-05-04T12:00:00Z")
    private val lisbon = AppointmentFixtures.lisbon
    private val tokyo = ZoneId.of("Asia/Tokyo")

    private fun timed(id: String, minute: Int, date: LocalDate = LocalDate.of(2026, 5, 4), duration: Int = 30) = AppointmentFixtures.appointment(id, AppointmentFixtures.timed(date, minute, duration, lisbon))

    private fun allDay(id: String, date: LocalDate) = AppointmentFixtures.appointment(id, AppointmentTime.AllDay(date, lisbon))

    private fun ids(list: List<Appointment>) = list.map { it.id }

    @Test
    fun anAppointmentInProgressIsStillUpcomingAndOneThatEndedIsPast() {
        // 12:00Z is 13:00 in Lisbon (summer).
        val inProgress = timed("in", 12 * 60 + 45, duration = 30)
        val ended = timed("ended", 12 * 60 + 15, duration = 30)
        val later = timed("later", 18 * 60)
        val split = AppointmentBuckets.split(listOf(ended, later, inProgress), now, lisbon)
        assertEquals(listOf("in", "later"), ids(split.upcoming))
        assertEquals(listOf("ended"), ids(split.past))
    }

    @Test
    fun allDayIsBucketedByTheDateInTheDeviceZone() {
        val day = allDay("d", LocalDate.of(2026, 5, 4))
        // Tokyo is already on 2026-05-04 evening, so the date is still today there; in Kiritimati (+14) it is 05-05.
        assertEquals(listOf("d"), ids(AppointmentBuckets.split(listOf(day), now, tokyo).upcoming))
        assertEquals(listOf("d"), ids(AppointmentBuckets.split(listOf(day), now, ZoneId.of("Pacific/Kiritimati")).past))
        assertEquals(listOf("d"), ids(AppointmentBuckets.split(listOf(day), now, ZoneId.of("Pacific/Pago_Pago")).upcoming))
    }

    @Test
    fun upcomingIsSoonestFirstPastIsNewestFirstAndTiesBreakById() {
        val list = listOf(timed("b", 900), timed("a", 900), timed("c", 1000), allDay("p1", LocalDate.of(2026, 5, 1)), timed("p2", 60, LocalDate.of(2026, 5, 3)))
        val split = AppointmentBuckets.split(list, now, lisbon)
        assertEquals(listOf("a", "b", "c"), ids(split.upcoming))
        assertEquals(listOf("p2", "p1"), ids(split.past))
    }

    @Test
    fun cancelledAppointmentsStayInTheirBucket() {
        val cancelled = AppointmentFixtures.appointment("x", AppointmentFixtures.timed(LocalDate.of(2026, 5, 9)), AppointmentStatus.CANCELLED)
        assertEquals(listOf("x"), ids(AppointmentBuckets.split(listOf(cancelled), now, lisbon).upcoming))
    }

    @Test
    fun forAnyListTheBucketsPartitionItInOrderWhateverTheInputOrder(): Unit = runBlocking {
        val appointment = Arb.int(0..7).map { n ->
            val date = LocalDate.of(2026, 5, 1 + n)
            if (n % 2 == 0) allDay("id$n", date) else timed("id$n", (n * 197) % 1440, date)
        }
        val zones = listOf(lisbon, tokyo, ZoneId.of("America/Sao_Paulo"))
        checkAll(Arb.list(appointment, 0..12), Arb.element(zones), Arb.long(0L..8L)) { list, zone, hours ->
            val at = now.plusSeconds(hours * 3600 * 24)
            val split = AppointmentBuckets.split(list, at, zone)
            assertEquals(list.map { it.id }.sorted(), (ids(split.upcoming) + ids(split.past)).sorted())
            assertEquals(split, AppointmentBuckets.split(list.reversed(), at, zone))
            assertEquals(split.upcoming, AppointmentBuckets.split(split.upcoming, at, zone).upcoming)
        }
    }
}
