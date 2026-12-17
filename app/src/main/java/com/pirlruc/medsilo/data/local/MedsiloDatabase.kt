package com.pirlruc.medsilo.data.local

import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.AutoMigrationSpec
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

/**
 * Encrypted Room database (SQLCipher), one file per person. Schema JSON is exported under
 * `app/schemas`. v1 held only [PersonProfileEntity]; v2 adds records, attachments, tags, and the
 * full-text index; v3 adds lab results and a full-text index over attachment report text;
 * v4 adds readings and the glucose display setting; v5 adds medications, dose schedules, the dose log and stock events; v6 adds appointments (with their full-text index), the
 * calendar copy of each, the link to a visit record, and the calendar setting. Migrations are [AutoMigration] only, never destructive. Every step
 * is additive (new tables only; no index of an existing table changes, which would make Room rebuild it), so
 * expand-then-contract does not apply.
 */
@Database(
    entities = [
        PersonProfileEntity::class,
        RecordEntity::class,
        RecordFtsEntity::class,
        AttachmentEntity::class,
        TagEntity::class,
        RecordTagCrossRef::class,
        LabResultEntity::class,
        AttachmentFtsEntity::class,
        ReadingEntity::class,
        GlucoseSettingEntity::class,
        MedicationEntity::class,
        DoseScheduleEntity::class,
        DoseLogEntity::class,
        StockEventEntity::class,
        AppointmentEntity::class,
        AppointmentFtsEntity::class,
        AppointmentEventEntity::class,
        AppointmentRecordEntity::class,
        CalendarSettingEntity::class,
        CalendarLeftoverEntity::class,
    ],
    version = 6,
    exportSchema = true,
    autoMigrations = [
        AutoMigration(from = 1, to = 2),
        AutoMigration(from = 2, to = 3, spec = MedsiloDatabase.RebuildAttachmentFts::class),
        AutoMigration(from = 3, to = 4),
        AutoMigration(from = 4, to = 5),
        AutoMigration(from = 5, to = 6),
    ],
)
abstract class MedsiloDatabase : RoomDatabase() {
    abstract fun personProfileDao(): PersonProfileDao

    abstract fun recordDao(): RecordDao

    abstract fun attachmentDao(): AttachmentDao

    abstract fun tagDao(): TagDao

    abstract fun labResultDao(): LabResultDao

    abstract fun readingDao(): ReadingDao

    abstract fun glucoseSettingDao(): GlucoseSettingDao

    abstract fun medicationDao(): MedicationDao

    abstract fun doseScheduleDao(): DoseScheduleDao

    abstract fun doseLogDao(): DoseLogDao

    abstract fun stockEventDao(): StockEventDao

    abstract fun appointmentDao(): AppointmentDao

    abstract fun appointmentDeletion(): AppointmentDeletion

    abstract fun appointmentEventDao(): AppointmentEventDao

    abstract fun appointmentRecordDao(): AppointmentRecordDao

    abstract fun calendarSettingDao(): CalendarSettingDao

    abstract fun calendarLeftoverDao(): CalendarLeftoverDao

    /**
     * Indexes any `extracted_text` that exists before the v3 index does, so the index matches its content table before
     * Room's open delegate creates the sync triggers. Phase 1 never wrote the column, so this normally scans nothing.
     */
    class RebuildAttachmentFts : AutoMigrationSpec {
        override fun onPostMigrate(connection: SQLiteConnection) {
            connection.execSQL("INSERT INTO `attachment_fts`(`attachment_fts`) VALUES('rebuild')")
        }
    }
}
