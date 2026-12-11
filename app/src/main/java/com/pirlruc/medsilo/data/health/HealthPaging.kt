package com.pirlruc.medsilo.data.health

import android.os.RemoteException
import com.pirlruc.medsilo.domain.reading.health.HcMapping
import java.io.IOException
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

/** One page of samples and the token of the next page, null on the last. */
internal class HcPage<T>(val items: List<T>, val nextToken: String?)

/** Paging and failure mapping of a Health Connect read, over a plain [fetch] so it runs without the client. */
internal object HealthPaging {
    const val PAGE_SIZE = 1000
    const val MAX_PAGES = 50
    private val pageTimeout = 30.seconds

    private class Collected<T>(val items: List<T>, val token: String?)

    /**
     * Fetches pages until none is left, [limit] samples are in, or [MAX_PAGES] were read, each page bounded by 30
     * seconds, then maps the first [limit] samples. Cancellation passes through; it is never a result.
     */
    suspend fun <T> read(limit: Int, map: (List<T>) -> HcMapping, fetch: suspend (String?) -> HcPage<T>): HealthReadResult = try {
        val got = collect(limit, fetch)
        if (got == null) {
            HealthReadResult.Failed(HealthFailure.TIMEOUT)
        } else {
            val mapped = map(got.items.take(limit))
            HealthReadResult.Samples(mapped.drafts, mapped.skipped, got.token != null || got.items.size > limit)
        }
    } catch (_: SecurityException) {
        HealthReadResult.PermissionMissing
    } catch (_: RemoteException) {
        HealthReadResult.Failed(HealthFailure.REMOTE)
    } catch (_: IOException) {
        HealthReadResult.Failed(HealthFailure.IO)
    } catch (_: IllegalStateException) {
        HealthReadResult.Failed(HealthFailure.STATE)
    }

    /** The samples and the token left over, or null when a page timed out. */
    private suspend fun <T> collect(limit: Int, fetch: suspend (String?) -> HcPage<T>): Collected<T>? {
        val items = ArrayList<T>()
        var token: String? = null
        var pages = 0
        do {
            currentCoroutineContext().ensureActive()
            val page = withTimeoutOrNull(pageTimeout) { fetch(token) } ?: return null
            items += page.items
            token = page.nextToken
            pages++
        } while (token != null && items.size < limit && pages < MAX_PAGES)
        return Collected(items, token)
    }
}
