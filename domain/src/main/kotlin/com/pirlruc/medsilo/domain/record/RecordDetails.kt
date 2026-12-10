package com.pirlruc.medsilo.domain.record

/** Fields that only one [RecordType] has. The other types' columns stay null. */
sealed class RecordDetails(val type: RecordType) {
    /** A record with no extra fields. */
    data object Other : RecordDetails(RecordType.OTHER)

    /** A lab panel. Result rows arrive later; for now it has no extra fields. */
    data object LabPanel : RecordDetails(RecordType.LAB_PANEL)

    /** A visit to a clinician. */
    data class Consultation(val specialty: String? = null, val clinician: String? = null) : RecordDetails(RecordType.CONSULTATION)

    /** A test, scan, or lab result; [examKind] names what was done. */
    data class Exam(val examKind: String? = null) : RecordDetails(RecordType.EXAM)

    /** A vaccination; [doseLabel] such as "2nd dose", and the vial [lotNumber]. */
    data class Vaccine(val doseLabel: String? = null, val lotNumber: String? = null) : RecordDetails(RecordType.VACCINE)

    /** The first day is the record's date; [endEpochDay] is the last day, inclusive. */
    data class SickLeave(val endEpochDay: Long? = null) : RecordDetails(RecordType.SICK_LEAVE)
}
