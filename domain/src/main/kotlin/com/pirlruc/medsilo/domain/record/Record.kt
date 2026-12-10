package com.pirlruc.medsilo.domain.record

/** Kind of medical record. [code] is the stable value stored in the database; never rename one. */
enum class RecordType(val code: String) {
    CONSULTATION("consultation"),
    EXAM("exam"),
    VACCINE("vaccine"),
    SICK_LEAVE("sick_leave"),
    LAB_PANEL("lab_panel"),
    OTHER("other"),
    ;

    companion object {
        /** The type stored as [code], or null for a code this build does not know. */
        fun fromCode(code: String): RecordType? = entries.firstOrNull { it.code == code }
    }
}

/** Allowed original file types. [code] is stored in the database. */
enum class MediaType(val code: String, val mime: String) {
    PDF("pdf", "application/pdf"),
    JPEG("jpeg", "image/jpeg"),
    PNG("png", "image/png"),
    HEIF("heif", "image/heif"),
    ;

    /** True for types a bitmap decoder opens. PDF is rendered page by page instead. */
    val isImage: Boolean get() = this != PDF

    companion object {
        /** The type stored as [code], or null for a code this build does not know. */
        fun fromCode(code: String): MediaType? = entries.firstOrNull { it.code == code }
    }
}

/** One original file of a record. The bytes live encrypted on disk under [id]. */
data class AttachmentInfo(
    val id: String,
    val recordId: String,
    val mediaType: MediaType,
    val displayName: String?,
    val plainSize: Long,
    val createdAt: Long,
    val sortOrder: Int,
    val formatVersion: Int,
)

/** A stored record with its tags and attachments. Dates are epoch days; times are epoch milliseconds. */
data class MedicalRecord(
    val id: String,
    val title: String,
    val dateEpochDay: Long,
    val provider: String?,
    val notes: String?,
    val details: RecordDetails,
    val createdAt: Long,
    val updatedAt: Long,
    val tags: List<String>,
    val attachments: List<AttachmentInfo>,
) {
    val type: RecordType get() = details.type
}
