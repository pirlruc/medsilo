package com.pirlruc.medsilo.data.health

import androidx.activity.result.contract.ActivityResultContract
import com.pirlruc.medsilo.domain.reading.ReadingDraft
import com.pirlruc.medsilo.domain.reading.ReadingKind
import java.time.Instant

/** Whether Health Connect can be used on this device. Only Android 14 and later has it in the framework. */
enum class HealthAvailability {
    AVAILABLE,

    /** Android 13 and earlier, or no Health Connect at all. The client is never called. */
    NOT_SUPPORTED,

    /** Health Connect is present but too old for this app. The person updates it in system settings. */
    UPDATE_OR_INSTALL_REQUIRED,
}

/** The outcome of one Health Connect read. [Failed.code] is a fixed code, never a message or a value. */
sealed interface HealthReadResult {
    /** [drafts] are unvalidated; [skipped] samples had no usable id or number; [truncated] means more existed than the limit. */
    data class Samples(val drafts: List<ReadingDraft>, val skipped: Int, val truncated: Boolean) : HealthReadResult

    /** The person has not allowed (or has revoked) read access for the kind. */
    data object PermissionMissing : HealthReadResult

    /** [availability][HealthReaderPort.availability] is not `AVAILABLE`. */
    data object Unavailable : HealthReadResult

    data class Failed(val code: String) : HealthReadResult
}

/** The fixed codes of [HealthReadResult.Failed]. */
object HealthFailure {
    const val TIMEOUT: String = "timeout"
    const val REMOTE: String = "remote"
    const val IO: String = "io"
    const val STATE: String = "state"
}

/**
 * Read-only access to Health Connect. There is no write method. Each [ReadingKind] has exactly one permission, and a
 * permission request names exactly one of them.
 */
interface HealthReaderPort {
    fun availability(): HealthAvailability

    /** The single Health Connect read permission of [kind]. */
    fun permissionFor(kind: ReadingKind): String

    /** The kinds whose read permission is granted now. Empty when unavailable or on failure. */
    suspend fun granted(): Set<ReadingKind>

    /**
     * The contract that shows the system permission dialog. Launch it with `setOf(permissionFor(kind))`: a set of
     * exactly one. The result is the set of permissions that are granted.
     */
    fun requestContract(): ActivityResultContract<Set<String>, Set<String>>

    /**
     * Reads [kind] with `from <= time < to`, oldest first, at most [limit] samples. Pages of 1000, each bounded by 30
     * seconds. Cancellation is not mapped to a result.
     */
    suspend fun read(kind: ReadingKind, from: Instant, to: Instant, limit: Int): HealthReadResult
}
