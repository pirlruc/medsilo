package com.pirlruc.medsilo.domain.record

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RecordModelTest {
    @Test
    fun typeCodesAreStableAndRoundTrip() {
        assertEquals(
            listOf("consultation", "exam", "vaccine", "sick_leave", "lab_panel", "other"),
            RecordType.entries.map { it.code },
        )
        RecordType.entries.forEach { assertEquals(it, RecordType.fromCode(it.code)) }
        assertNull(RecordType.fromCode("nope"))
    }

    @Test
    fun mediaCodesRoundTripAndPdfIsNotAnImage() {
        MediaType.entries.forEach { assertEquals(it, MediaType.fromCode(it.code)) }
        assertNull(MediaType.fromCode("gif"))
        assertFalse(MediaType.PDF.isImage)
        assertTrue(MediaType.HEIF.isImage)
        assertEquals("application/pdf", MediaType.PDF.mime)
    }

    @Test
    fun detailsKnowTheirType() {
        assertEquals(RecordType.OTHER, RecordDetails.Other.type)
        assertEquals(RecordType.LAB_PANEL, RecordDetails.LabPanel.type)
        assertEquals(RecordType.EXAM, RecordDetails.Exam().type)
        assertEquals(RecordType.VACCINE, RecordDetails.Vaccine().type)
        assertEquals(RecordType.CONSULTATION, RecordDetails.Consultation().type)
        val record = MedicalRecord("id", "t", 1, null, null, RecordDetails.SickLeave(2), 3, 4, emptyList(), emptyList())
        assertEquals(RecordType.SICK_LEAVE, record.type)
        assertEquals(RecordQuery(), RecordQuery(text = ""))
    }
}
