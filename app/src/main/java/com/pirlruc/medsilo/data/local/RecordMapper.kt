package com.pirlruc.medsilo.data.local

import com.pirlruc.medsilo.domain.record.AttachmentInfo
import com.pirlruc.medsilo.domain.record.MediaType
import com.pirlruc.medsilo.domain.record.MedicalRecord
import com.pirlruc.medsilo.domain.record.RecordDetails
import com.pirlruc.medsilo.domain.record.RecordDraft
import com.pirlruc.medsilo.domain.record.RecordType

/** Rows to domain models and back. Only the columns of a record's own type are ever set. */
internal object RecordMapper {
    fun toEntity(id: String, draft: RecordDraft, createdAt: Long, updatedAt: Long): RecordEntity {
        val base = RecordEntity(
            id = id,
            type = draft.details.type.code,
            title = draft.title,
            dateEpochDay = draft.dateEpochDay,
            provider = draft.provider,
            notes = draft.notes,
            createdAt = createdAt,
            updatedAt = updatedAt,
            endEpochDay = null,
            specialty = null,
            clinician = null,
            examKind = null,
            doseLabel = null,
            lotNumber = null,
        )
        return when (val details = draft.details) {
            RecordDetails.Other, RecordDetails.LabPanel -> base
            is RecordDetails.Consultation -> base.copy(specialty = details.specialty, clinician = details.clinician)
            is RecordDetails.Exam -> base.copy(examKind = details.examKind)
            is RecordDetails.Vaccine -> base.copy(doseLabel = details.doseLabel, lotNumber = details.lotNumber)
            is RecordDetails.SickLeave -> base.copy(endEpochDay = details.endEpochDay)
        }
    }

    /** The draft that would store [full] unchanged, for a header patch that must pass the record rules again. */
    fun draftOf(full: RecordFull): RecordDraft = toDomain(full).let {
        RecordDraft(it.title, it.dateEpochDay, it.provider, it.notes, it.details, it.tags)
    }

    fun toDomain(full: RecordFull): MedicalRecord {
        val row = full.record
        return MedicalRecord(
            id = row.id,
            title = row.title,
            dateEpochDay = row.dateEpochDay,
            provider = row.provider,
            notes = row.notes,
            details = details(row),
            createdAt = row.createdAt,
            updatedAt = row.updatedAt,
            tags = full.tags.map { it.name }.sortedBy { it.lowercase() },
            attachments = full.attachments.mapNotNull(::toDomain).sortedWith(compareBy({ it.sortOrder }, { it.createdAt })),
        )
    }

    /** Null for a file type this build does not know, so it is not offered to a viewer that cannot open it. */
    fun toDomain(row: AttachmentEntity): AttachmentInfo? = MediaType.fromCode(row.mediaType)?.let { toInfo(row, it) }

    fun toInfo(row: AttachmentEntity, media: MediaType): AttachmentInfo = AttachmentInfo(
        id = row.id,
        recordId = row.recordId,
        mediaType = media,
        displayName = row.displayName,
        plainSize = row.plainSize,
        createdAt = row.createdAt,
        sortOrder = row.sortOrder,
        formatVersion = row.formatVersion,
    )

    private fun details(row: RecordEntity): RecordDetails = when (RecordType.fromCode(row.type)) {
        RecordType.CONSULTATION -> RecordDetails.Consultation(row.specialty, row.clinician)
        RecordType.EXAM -> RecordDetails.Exam(row.examKind)
        RecordType.VACCINE -> RecordDetails.Vaccine(row.doseLabel, row.lotNumber)
        RecordType.SICK_LEAVE -> RecordDetails.SickLeave(row.endEpochDay)
        RecordType.LAB_PANEL -> RecordDetails.LabPanel
        else -> RecordDetails.Other
    }
}
