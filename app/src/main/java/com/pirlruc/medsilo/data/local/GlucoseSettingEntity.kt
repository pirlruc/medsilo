package com.pirlruc.medsilo.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * The one-row glucose display setting (id always 1). The range is kept in the unit it was entered in, as the text
 * typed, so nothing is converted or rounded at save and a reading equal to a bound in that unit stays within.
 */
@Entity(tableName = "glucose_setting")
data class GlucoseSettingEntity(
    @PrimaryKey val id: Int,
    /** `GlucoseUnit.symbol`. */
    @ColumnInfo(name = "display_unit") val displayUnit: String,
    /** `GlucoseUnit.symbol` of the unit the range was entered in. */
    @ColumnInfo(name = "range_unit") val rangeUnit: String,
    @ColumnInfo(name = "range_low_text") val rangeLowText: String,
    @ColumnInfo(name = "range_high_text") val rangeHighText: String,
) {
    companion object {
        /** The only row id. */
        const val ROW_ID: Int = 1
    }
}
