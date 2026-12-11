package com.pirlruc.medsilo.data.health

import android.content.Context
import android.os.Build
import androidx.activity.result.contract.ActivityResultContract
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.records.BloodGlucoseRecord
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import com.pirlruc.medsilo.domain.reading.ReadingKind
import com.pirlruc.medsilo.domain.reading.health.HcGlucoseSample
import com.pirlruc.medsilo.domain.reading.health.HcPressureSample
import com.pirlruc.medsilo.domain.reading.health.HcWeightSample
import com.pirlruc.medsilo.domain.reading.health.HealthRecordMapper
import java.time.Instant
import java.time.ZoneId
import kotlin.reflect.KClass

/**
 * The only file that imports the Health Connect client. Android 14 and later only: below that the client is never
 * called. Read-only: it has no write call. Paging, failure mapping and sample mapping live in [HealthPaging] and
 * [HealthRecordMapper], which the JVM tests cover; this adapter needs the real service.
 */
class HealthConnectReader(private val context: Context) : HealthReaderPort {
    private val client by lazy { HealthConnectClient.getOrCreate(context) }

    override fun availability(): HealthAvailability = when {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> HealthAvailability.NOT_SUPPORTED
        else -> when (HealthConnectClient.getSdkStatus(context)) {
            HealthConnectClient.SDK_AVAILABLE -> HealthAvailability.AVAILABLE
            HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> HealthAvailability.UPDATE_OR_INSTALL_REQUIRED
            else -> HealthAvailability.NOT_SUPPORTED
        }
    }

    override fun permissionFor(kind: ReadingKind): String = HealthPermissions.of(kind)

    override suspend fun granted(): Set<ReadingKind> = if (availability() ==
        HealthAvailability.AVAILABLE
    ) {
        HealthPermissions.kinds(client.permissionController.getGrantedPermissions())
    } else {
        emptySet()
    }

    override fun requestContract(): ActivityResultContract<Set<String>, Set<String>> =
        PermissionController.createRequestPermissionResultContract()

    override suspend fun read(kind: ReadingKind, from: Instant, to: Instant, limit: Int): HealthReadResult {
        if (availability() != HealthAvailability.AVAILABLE) return HealthReadResult.Unavailable
        return when (kind) {
            ReadingKind.GLUCOSE -> HealthPaging.read(limit, { HealthRecordMapper.glucose(it, ::offsetAt) }) { token ->
                page(BloodGlucoseRecord::class, from, to, token) {
                    HcGlucoseSample(
                        it.metadata.id,
                        it.time.toEpochMilli(),
                        it.zoneOffset?.totalSeconds,
                        it.level.inMillimolesPerLiter,
                        it.relationToMeal,
                    )
                }
            }
            ReadingKind.BLOOD_PRESSURE -> HealthPaging.read(limit, { HealthRecordMapper.pressure(it, ::offsetAt) }) { token ->
                page(BloodPressureRecord::class, from, to, token) {
                    HcPressureSample(
                        it.metadata.id,
                        it.time.toEpochMilli(),
                        it.zoneOffset?.totalSeconds,
                        it.systolic.inMillimetersOfMercury,
                        it.diastolic.inMillimetersOfMercury,
                    )
                }
            }
            ReadingKind.WEIGHT -> HealthPaging.read(limit, { HealthRecordMapper.weight(it, ::offsetAt) }) { token ->
                page(WeightRecord::class, from, to, token) {
                    HcWeightSample(it.metadata.id, it.time.toEpochMilli(), it.zoneOffset?.totalSeconds, it.weight.inKilograms)
                }
            }
        }
    }

    private suspend fun <R : Record, T> page(type: KClass<R>, from: Instant, to: Instant, token: String?, sample: (R) -> T): HcPage<T> {
        val response = client.readRecords(
            ReadRecordsRequest(
                recordType = type,
                timeRangeFilter = TimeRangeFilter.between(from, to),
                ascendingOrder = true,
                pageSize = HealthPaging.PAGE_SIZE,
                pageToken = token,
            ),
        )
        return HcPage(response.records.map(sample), response.pageToken)
    }

    private fun offsetAt(instant: Instant): Int = ZoneId.systemDefault().rules.getOffset(instant).totalSeconds
}
