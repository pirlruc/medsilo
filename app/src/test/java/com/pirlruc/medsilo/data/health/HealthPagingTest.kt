package com.pirlruc.medsilo.data.health

import android.os.RemoteException
import com.pirlruc.medsilo.domain.reading.ReadingKind
import com.pirlruc.medsilo.domain.reading.health.HcMapping
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HealthPagingTest {
    private val map: (List<Int>) -> HcMapping = { HcMapping(emptyList(), it.size) }

    private fun page(size: Int, next: String?) = HcPage(List(size) { it }, next)

    @Test
    fun readsPagesUntilTheTokenRunsOut() = runTest {
        val tokens = mutableListOf<String?>()
        val result = HealthPaging.read(50_000, map) { token ->
            tokens += token
            if (token == null) page(1000, "a") else page(300, null)
        }
        assertEquals(listOf(null, "a"), tokens)
        assertEquals(HealthReadResult.Samples(emptyList(), 1300, false), result)
    }

    @Test
    fun stopsAtTheLimitAndReportsTruncation() = runTest {
        val result = HealthPaging.read(1500, map) { page(1000, "more") }
        assertEquals(HealthReadResult.Samples(emptyList(), 1500, true), result)
    }

    @Test
    fun exactlyTheLimitWithNoTokenIsNotTruncated() = runTest {
        val result = HealthPaging.read(1000, map) { page(1000, null) }
        assertEquals(HealthReadResult.Samples(emptyList(), 1000, false), result)
    }

    @Test
    fun stopsAtFiftyPages() = runTest {
        var pages = 0
        val result = HealthPaging.read(Int.MAX_VALUE, map) {
            pages++
            page(1, "next")
        }
        assertEquals(HealthPaging.MAX_PAGES, pages)
        assertEquals(HealthReadResult.Samples(emptyList(), HealthPaging.MAX_PAGES, true), result)
    }

    @Test
    fun aStalledPageIsATimeoutNotACancellation() = runTest {
        val result = async { HealthPaging.read(10, map) { awaitCancellation() } }
        advanceTimeBy(30_001)
        runCurrent()
        assertEquals(HealthReadResult.Failed(HealthFailure.TIMEOUT), result.await())
    }

    @Test
    fun exceptionsMapToFixedResults() = runTest {
        suspend fun outcome(error: Throwable): HealthReadResult = HealthPaging.read(10, map) { throw error }
        assertEquals(HealthReadResult.PermissionMissing, outcome(SecurityException("secret")))
        assertEquals(HealthReadResult.Failed(HealthFailure.REMOTE), outcome(RemoteException("secret")))
        assertEquals(HealthReadResult.Failed(HealthFailure.IO), outcome(IOException("secret")))
        assertEquals(HealthReadResult.Failed(HealthFailure.STATE), outcome(IllegalStateException("secret")))
    }

    @Test
    fun cancellationPassesThrough() = runTest {
        val started = CompletableDeferred<Unit>()
        val job = async {
            HealthPaging.read(10, map) {
                started.complete(Unit)
                awaitCancellation()
            }
        }
        runCurrent()
        assertTrue(started.isCompleted)
        job.cancel()
        runCurrent()
        assertTrue(job.isCancelled)
        assertTrue(runCatching { job.await() }.exceptionOrNull() is CancellationException)
    }

    @Test
    fun permissionsAreOnePerKindAndReadOnly() {
        val names = ReadingKind.entries.map(HealthPermissions::of)
        assertEquals(3, names.toSet().size)
        assertTrue(names.all { it.startsWith("android.permission.health.READ_") })
        assertEquals(setOf(ReadingKind.WEIGHT), HealthPermissions.kinds(setOf(HealthPermissions.of(ReadingKind.WEIGHT), "android.permission.health.WRITE_WEIGHT")))
        assertEquals(emptySet<ReadingKind>(), HealthPermissions.kinds(emptySet()))
    }
}
