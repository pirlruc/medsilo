package com.pirlruc.medsilo.data.health

import com.pirlruc.medsilo.domain.reading.ReadingKind

/** The three Health Connect read permissions the manifest requests: one per [ReadingKind], no write and no history. */
internal object HealthPermissions {
    private val byKind = mapOf(
        ReadingKind.GLUCOSE to "android.permission.health.READ_BLOOD_GLUCOSE",
        ReadingKind.BLOOD_PRESSURE to "android.permission.health.READ_BLOOD_PRESSURE",
        ReadingKind.WEIGHT to "android.permission.health.READ_WEIGHT",
    )

    fun of(kind: ReadingKind): String = byKind.getValue(kind)

    /** The kinds among [permissions]; names that are not one of the three are ignored. */
    fun kinds(permissions: Set<String>): Set<ReadingKind> = byKind.filterValues { it in permissions }.keys
}
