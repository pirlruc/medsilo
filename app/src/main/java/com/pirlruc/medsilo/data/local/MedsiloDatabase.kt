package com.pirlruc.medsilo.data.local

import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.RoomDatabase

/**
 * Encrypted Room database (SQLCipher), one file per person. Schema JSON is exported under
 * `app/schemas`. v1 held only [PersonProfileEntity]; v2 adds records, attachments, tags, and the
 * full-text index. Migrations are [AutoMigration] only.
 */
@Database(
    entities = [
        PersonProfileEntity::class,
        RecordEntity::class,
        RecordFtsEntity::class,
        AttachmentEntity::class,
        TagEntity::class,
        RecordTagCrossRef::class,
    ],
    version = 2,
    exportSchema = true,
    autoMigrations = [AutoMigration(from = 1, to = 2)],
)
abstract class MedsiloDatabase : RoomDatabase() {
    abstract fun personProfileDao(): PersonProfileDao

    abstract fun recordDao(): RecordDao

    abstract fun attachmentDao(): AttachmentDao

    abstract fun tagDao(): TagDao
}
