package com.pirlruc.medsilo.data.local

import androidx.room.Database
import androidx.room.RoomDatabase

/**
 * Encrypted Room database (SQLCipher), one file per person. Schema JSON is exported under
 * `app/schemas`. v1 holds only [PersonProfileEntity]; records and attachments arrive later.
 */
@Database(
    entities = [PersonProfileEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class MedsiloDatabase : RoomDatabase() {
    abstract fun personProfileDao(): PersonProfileDao
}
