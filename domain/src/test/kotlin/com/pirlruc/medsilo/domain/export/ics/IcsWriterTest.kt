package com.pirlruc.medsilo.domain.export.ics

import com.pirlruc.medsilo.domain.appointment.Appointment
import com.pirlruc.medsilo.domain.appointment.AppointmentStatus
import com.pirlruc.medsilo.domain.appointment.AppointmentTime
import com.pirlruc.medsilo.domain.appointment.EventLabels
import com.pirlruc.medsilo.domain.appointment.EventShare
import com.pirlruc.medsilo.domain.appointment.EventText
import com.pirlruc.medsilo.domain.appointment.ReminderChoice
import io.kotest.property.Arb
import io.kotest.property.arbitrary.Codepoint
import io.kotest.property.arbitrary.arabic
import io.kotest.property.arbitrary.ascii
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class IcsWriterTest {
    private val uid = "6f1c9a7e-2b44-4d1e-9a51-0c2f5b7d8e90"
    private val now = Instant.parse("2026-12-15T10:15:00Z").toEpochMilli()
    private val writer = IcsWriter { now }
    private val en = EventLabels("Appointment", "With:")
    private val pt = EventLabels("Compromisso", "Com:")
    private val lisbon = ZoneId.of("Europe/Lisbon")
    private val timed = AppointmentTime.Timed(LocalDate.of(2026, 12, 18), 9 * 60 + 30, 30, lisbon)

    private fun appointment(
        time: AppointmentTime = timed,
        share: EventShare = EventShare(),
        revision: Int = 3,
        status: AppointmentStatus = AppointmentStatus.PLANNED,
    ) = Appointment(
        id = "a1",
        icsUid = uid,
        time = time,
        reason = "Motivo de teste",
        provider = "Dra. Sintética",
        place = "Clínica São João; Rua das Flores, 12",
        prepNotes = "Levar análises, exames e a lista de medicação; jejum de 8 horas, sem café, chá ou açúcar.\nChegar 15 minutos antes, por favor.",
        status = status,
        share = share,
        reminder = ReminderChoice.ONE_DAY,
        revision = revision,
        createdAt = 1,
        updatedAt = 1,
    )

    /** Reads a golden from `fixtures/synthetic/ics`, dropping exactly the one marker line and keeping every other byte. */
    private fun golden(name: String): ByteArray {
        val raw = File("../fixtures/synthetic/ics/$name").readBytes()
        val marker = "SYNTHETIC-FIXTURE".toByteArray(Charsets.US_ASCII)
        val end = raw.indexOf('\n'.code.toByte())
        check(end >= marker.size && raw.copyOfRange(0, marker.size).contentEquals(marker)) { "$name lacks the SYNTHETIC-FIXTURE marker line" }
        return raw.copyOfRange(end + 1, raw.size)
    }

    private fun export(appointment: Appointment, labels: EventLabels) = writer.write(appointment, EventText.of(appointment, labels))

    @Test
    fun theDefaultFileMatchesTheGoldenInEnglishAndPortuguese() {
        assertEquals(golden("en-default.ics").toList(), export(appointment(), en).toList())
        assertEquals(golden("pt-PT-default.ics").toList(), export(appointment(), pt).toList())
    }

    @Test
    fun allOptInsMatchTheGoldenWithFoldedMultibyteLines() {
        val share = EventShare(reason = true, provider = true, place = true, notes = true, ownTitle = "Consulta de revisão, 2ª fase")
        assertEquals(golden("pt-PT-all.ics").toList(), export(appointment(share = share), pt).toList())
    }

    @Test
    fun anAllDayEventUsesValueDateAndTheNextDayAndNeverATimeZone() {
        val allDay = appointment(AppointmentTime.AllDay(LocalDate.of(2026, 12, 18), lisbon), revision = 1)
        assertEquals(golden("en-all-day.ics").toList(), export(allDay, en).toList())
        val month = appointment(AppointmentTime.AllDay(LocalDate.of(2026, 12, 31), lisbon))
        val lines = IcsUnfolder.unfold(export(month, en))
        assertEquals("DTEND;VALUE=DATE:20270101", lines.first { it.startsWith("DTEND") })
    }

    @Test
    fun aTimedEventIsInUtcWhateverTheZone() {
        val tokyo = appointment(AppointmentTime.Timed(LocalDate.of(2026, 7, 1), 60, 90, ZoneId.of("Asia/Tokyo")))
        val lines = IcsUnfolder.unfold(export(tokyo, en))
        assertTrue("DTSTART:20260630T160000Z" in lines)
        assertTrue("DTEND:20260630T173000Z" in lines)
        assertTrue(lines.none { it.contains("TZID") })
    }

    @Test
    fun aGapTimeIsWrittenAsTheResolvedInstant() {
        // 2026-03-29 01:30 does not exist in Lisbon (clocks go from 01:00 to 02:00): it resolves to 02:30 local, 01:30Z.
        val gap = appointment(AppointmentTime.Timed(LocalDate.of(2026, 3, 29), 90, 30, lisbon))
        assertTrue("DTSTART:20260329T013000Z" in IcsUnfolder.unfold(export(gap, en)))
    }

    @Test
    fun theUidIsTheIcsUidAndTheSequenceIsTheRevisionAndThereIsNoAlarm() {
        val eventUid = "11111111-2222-4333-8444-555555555555"
        val text = String(export(appointment(), en), Charsets.UTF_8)
        assertTrue("UID:$uid\r\n" in text)
        assertFalse(eventUid in text)
        assertTrue("SEQUENCE:3\r\n" in text)
        assertTrue("CLASS:PRIVATE\r\n" in text)
        assertFalse("VALARM" in text)
    }

    @Test
    fun aCancelledAppointmentCannotBeExported() {
        val cancelled = appointment(status = AppointmentStatus.CANCELLED)
        val failure = assertThrows(IllegalArgumentException::class.java) { export(cancelled, en) }
        assertEquals("A cancelled appointment cannot be exported.", failure.message)
    }

    @Test
    fun theDefaultFileHoldsNoOptInTextNoLocationAndNoDescription() {
        val lines = IcsUnfolder.unfold(export(appointment(), en))
        assertNull(IcsUnfolder.value(lines, "LOCATION"))
        assertNull(IcsUnfolder.value(lines, "DESCRIPTION"))
        val text = lines.joinToString("\n")
        listOf("Motivo", "Sintética", "Clínica", "Levar").forEach { assertFalse(it in text, it) }
    }

    @Test
    fun anyAppointmentGivesValidFoldedCrlfUtf8WithoutAlarmOrOptedOutText(): Unit = runBlocking {
        val words = Arb.choice(Arb.string(0, 160, Codepoint.ascii()), Arb.string(0, 160, Codepoint.arabic()))
        checkAll(Arb.int(0, EventShare.ALL), Arb.int(0, 2000), words, words) { mask, minute, own, notes ->
            val time = if (minute % 2 == 0) AppointmentTime.Timed(LocalDate.of(2026, 1 + minute % 12, 1 + minute % 28), minute % 1440, 5 + minute % 1000, lisbon) else AppointmentTime.AllDay(LocalDate.of(2026, 1 + minute % 12, 1 + minute % 28), lisbon)
            val share = EventShare.fromMask(mask, own.trim().ifEmpty { null })!!
            val subject = appointment(time, share).copy(prepNotes = notes.trim().ifEmpty { null })
            val bytes = export(subject, en)
            val lines = IcsUnfolder.unfold(bytes)
            IcsUnfolder.physicalLines(bytes).forEach { assertTrue(it.toByteArray(Charsets.UTF_8).size <= 75) }
            assertEquals(uid, IcsUnfolder.value(lines, "UID"))
            assertFalse(lines.any { it.contains("VALARM") })
            val expected = EventText.of(subject, en)
            assertEquals(expected.location?.let(IcsUnfolder::normalised), IcsUnfolder.value(lines, "LOCATION"))
            assertEquals(expected.description?.let(IcsUnfolder::normalised), IcsUnfolder.value(lines, "DESCRIPTION"))
        }
    }
}
