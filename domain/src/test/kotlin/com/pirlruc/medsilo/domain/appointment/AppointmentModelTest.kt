package com.pirlruc.medsilo.domain.appointment

import com.pirlruc.medsilo.domain.record.RecordDetails
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class AppointmentModelTest {
    @Test
    fun statusAndReminderCodesRoundTripAndUnknownOnesAreNull() {
        AppointmentStatus.entries.forEach { assertEquals(it, AppointmentStatus.fromCode(it.code)) }
        assertNull(AppointmentStatus.fromCode("DONE"))
        ReminderChoice.entries.forEach { assertEquals(it, ReminderChoice.fromMinutes(it.minutes)) }
        assertNull(ReminderChoice.fromMinutes(15))
        assertEquals(listOf(null, 60, 1440), ReminderChoice.entries.map { it.minutes })
    }

    @Test
    fun theShareMaskUsesFixedBitsAndRoundTripsForEveryCombination() {
        assertEquals(0, EventShare().mask)
        assertEquals(1, EventShare(reason = true).mask)
        assertEquals(2, EventShare(provider = true).mask)
        assertEquals(4, EventShare(place = true).mask)
        assertEquals(8, EventShare(notes = true).mask)
        (0..EventShare.ALL).forEach { mask ->
            val share = EventShare.fromMask(mask, "t")
            assertEquals(mask, share?.mask)
            assertEquals("t", share?.ownTitle)
        }
        assertNull(EventShare.fromMask(16, null))
        assertNull(EventShare.fromMask(-1, null))
    }

    @Test
    fun aVisitDraftIsAConsultationWithTheDateProviderAndReasonAsTitle() {
        val appointment = AppointmentFixtures.appointment().copy(prepNotes = "bring the card")
        val draft = VisitRecord.draftFor(appointment, "Visit")
        assertEquals("Synthetic check-up", draft.title)
        assertEquals(appointment.time.date.toEpochDay(), draft.dateEpochDay)
        assertEquals("Clinic A", draft.provider)
        assertEquals(RecordDetails.Consultation(null, null), draft.details)
        assertNull(draft.notes)
        assertEquals("Visit", VisitRecord.draftFor(appointment.copy(reason = null), "Visit").title)
    }
}
