package com.pirlruc.medsilo.domain.appointment

import com.pirlruc.medsilo.domain.record.RecordDetails
import com.pirlruc.medsilo.domain.record.RecordDraft

/** The record a person makes from "Record this visit". Pure. */
object VisitRecord {
    /**
     * A consultation draft for [appointment]: its date, its provider, and its reason as the title. Prep notes are not
     * copied. [fallbackTitle] (localized by the caller) stands in when there is no reason.
     */
    fun draftFor(appointment: Appointment, fallbackTitle: String): RecordDraft = RecordDraft(
        title = appointment.reason ?: fallbackTitle,
        dateEpochDay = appointment.time.date.toEpochDay(),
        provider = appointment.provider,
        details = RecordDetails.Consultation(null, null),
    )
}
