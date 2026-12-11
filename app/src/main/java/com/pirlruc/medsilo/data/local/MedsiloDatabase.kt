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
 * full-text index; v3 adds lab results and a full-text index over attachment report text. Migrations are
 * [AutoMigration] only, never destructive. Both steps are additive (new tables only), so expand-then-contract does not apply.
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
    ],
    version = 3,
    exportSchema = true,
    autoMigrations = [
        AutoMigration(from = 1, to = 2),
        AutoMigration(from = 2, to = 3, spec = MedsiloDatabase.RebuildAttachmentFts::class),
    ],
)
abstract class MedsiloDatabase : RoomDatabase() {
    abstract fun personProfileDao(): PersonProfileDao

    abstract fun recordDao(): RecordDao

    abstract fun attachmentDao(): AttachmentDao

    abstract fun tagDao(): TagDao

    abstract fun labResultDao(): LabResultDao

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
