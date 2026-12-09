package com.pirlruc.medsilo.data

import com.pirlruc.medsilo.data.local.PersonProfileDao
import com.pirlruc.medsilo.data.local.PersonProfileEntity

/** Profile row of the person whose database is currently open. */
class PersonProfileRepository(private val dao: PersonProfileDao, private val nowMs: () -> Long = System::currentTimeMillis) {
    /** Creates the profile on first open and returns the stored row afterwards. */
    suspend fun ensure(id: String, displayName: String): PersonProfileEntity {
        dao.insertIfAbsent(PersonProfileEntity(id = id, displayName = displayName, birthYear = null, createdAt = nowMs()))
        return checkNotNull(dao.find(id)) { "Profile row missing after insert." }
    }

    /** Sets or clears the birth year. Returns false when the profile does not exist or the year is implausible. */
    suspend fun setBirthYear(id: String, year: Int?): Boolean {
        if (year != null && year !in MIN_YEAR..MAX_YEAR) return false
        val current = dao.find(id) ?: return false
        dao.upsert(current.copy(birthYear = year))
        return true
    }

    private companion object {
        const val MIN_YEAR: Int = 1900
        const val MAX_YEAR: Int = 2100
    }
}
